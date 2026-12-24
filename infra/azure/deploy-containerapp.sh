#!/usr/bin/env bash
set -euo pipefail

# Run after the matching Docker Hub sha-<commit> image has been published.
: "${SERVICE_NAME:?Missing SERVICE_NAME}"
: "${AZURE_SUBSCRIPTION_ID:?Missing AZURE_SUBSCRIPTION_ID}"
: "${AZURE_RESOURCE_GROUP:?Missing AZURE_RESOURCE_GROUP}"
: "${DOCKERHUB_USERNAME:?Missing DOCKERHUB_USERNAME}"
: "${GITHUB_SHA:?Missing GITHUB_SHA}"

case "$SERVICE_NAME" in
  config-server|eureka-server|msvc-products|msvc-details-order|msvc-customer|msvc-orders|msvc-oauth|msvc-gateway) ;;
  *) echo 'Unsupported service name.' >&2; exit 1 ;;
esac
[[ "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ ]] || { echo 'Expected full commit SHA.' >&2; exit 1; }
[[ "$AZURE_SUBSCRIPTION_ID" == '26da635b-edaa-447e-a63c-444542093251' && "$AZURE_RESOURCE_GROUP" == 'rg-order-management' ]] || {
  echo 'Unexpected deployment target.' >&2; exit 1;
}
[[ "$DOCKERHUB_USERNAME" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || { echo 'Invalid Docker Hub namespace.' >&2; exit 1; }
for tool in az jq python3 script; do command -v "$tool" >/dev/null; done

poll_seconds="${DEPLOY_POLL_SECONDS:-10}"
attempts="${DEPLOY_ATTEMPTS:-30}"
[[ "$poll_seconds" =~ ^[0-9]+$ && "$attempts" =~ ^[1-9][0-9]*$ ]] || exit 1
common=(--subscription "$AZURE_SUBSCRIPTION_ID" --resource-group "$AZURE_RESOURCE_GROUP" --name "$SERVICE_NAME" --only-show-errors)

app=$(az containerapp show "${common[@]}" --output json)
running=$(jq -r '.properties.runningStatus' <<<"$app")
if [[ "$running" == Stopped || "$running" == Stopping ]]; then
  echo '::notice::CD skipped: Container App is stopped. Start the lab explicitly before deploying.'
  if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
    printf '### Azure deployment: %s\n\nSkipped: the app is stopped. Docker Hub publication is available; no Azure resource was started.\n' "$SERVICE_NAME" >>"$GITHUB_STEP_SUMMARY"
  fi
  exit 0
fi
[[ "$running" == Running ]] || { echo 'Container App is not in a deployable state.' >&2; exit 1; }
[[ $(jq -r '.properties.configuration.activeRevisionsMode' <<<"$app") == 'Single' ]] || {
  echo 'This deployment expects Single revision mode.' >&2; exit 1;
}
port=$(jq -r '.properties.configuration.ingress.targetPort' <<<"$app")
[[ "$port" =~ ^[0-9]+$ ]] || exit 1
image="docker.io/$DOCKERHUB_USERNAME/$SERVICE_NAME:sha-$GITHUB_SHA"
echo "Deploying $image to $SERVICE_NAME"

updated=$(az containerapp update "${common[@]}" --container-name "$SERVICE_NAME" --image "$image" \
  --query '{revision:properties.latestRevisionName,fqdn:properties.configuration.ingress.fqdn}' --output json)
revision=$(jq -r '.revision' <<<"$updated")
[[ "$revision" == "$SERVICE_NAME--"* && "$revision" =~ ^[a-z0-9-]+$ ]] || { echo 'Invalid new revision name.' >&2; exit 1; }

ready=false
for ((attempt=1; attempt<=attempts; attempt++)); do
  state=$(az containerapp revision show "${common[@]}" --revision "$revision" \
    --query '{health:properties.healthState,state:properties.provisioningState}' --output json)
  if [[ $(jq -r '.health' <<<"$state") == 'Healthy' && $(jq -r '.state' <<<"$state") == 'Provisioned' ]]; then
    ready=true; break
  fi
  echo "Waiting for revision $revision ($attempt/$attempts)"
  sleep "$poll_seconds"
done
[[ "$ready" == true ]] || { echo 'New revision did not become Healthy.' >&2; exit 1; }

replicas=$(az containerapp replica list "${common[@]}" --revision "$revision" --output json)
replica=$(jq -r --arg name "$SERVICE_NAME" '[.[] | select(any(.properties.containers[]; .name == $name and .ready == true)) | .name][0] // empty' <<<"$replicas")
[[ "$replica" =~ ^[a-z0-9-]+$ ]] || { echo 'No ready replica was found.' >&2; exit 1; }

# A PTY is required by the Linux Azure CLI exec client. This request runs in the
# exact new replica, so internal apps need no public ingress or firewall change.
read_private_json() {
  local url="$1" command_text raw
  [[ "$url" =~ ^http://localhost:[0-9]+/[a-zA-Z0-9/_.-]+$ || "$url" =~ ^https://[a-z0-9.-]+\.azurecontainerapps\.io/[a-zA-Z0-9/_.-]+$ ]] || return 1
  printf -v command_text '%q ' az containerapp exec "${common[@]}" --revision "$revision" \
    --replica "$replica" --container "$SERVICE_NAME" --command "wget -q -T 15 -O- --header=Accept:application/json $url"
  raw=$(TERM=xterm script -q -e -c "stty rows 40 cols 200; exec $command_text" /dev/null 2>&1) || return 1
  printf '%s' "$raw" | python3 -c '
import json, re, sys
text = sys.stdin.read()
text = re.sub(r"\x1b\][^\x07]*(?:\x07|\x1b\\)", "", text)
text = re.sub(r"\x1b\[[0-?]*[ -/]*[@-~]", "", text)
start, end = text.find("{"), text.rfind("}")
if start < 0 or end < start:
    sys.exit(1)
try:
    value = json.loads(text[start:end+1])
except ValueError:
    sys.exit(1)
print(json.dumps(value))
'
}

healthy=false
for ((attempt=1; attempt<=12; attempt++)); do
  if health=$(read_private_json "http://localhost:$port/actuator/health") && \
      jq -e '.status == "UP"' >/dev/null <<<"$health"; then
    healthy=true; break
  fi
  echo "Waiting for application health ($attempt/12)"
  sleep "$poll_seconds"
done
[[ "$healthy" == true ]] || { echo 'Application health is not UP.' >&2; exit 1; }

case "$SERVICE_NAME" in
  msvc-products|msvc-details-order|msvc-customer|msvc-orders)
    jq -e '.components.db.status == "UP" and .components.redis.status == "UP"' >/dev/null <<<"$health" ;;
  msvc-oauth)
    jq -e '.components.redis.status == "UP"' >/dev/null <<<"$health" ;;
esac

if [[ "$SERVICE_NAME" == msvc-* ]]; then
  eureka_url=$(jq -r --arg name "$SERVICE_NAME" '.properties.template.containers[] | select(.name == $name) | .env[] | select(.name == "EUREKA_URL") | .value' <<<"$app")
  registered=false
  for ((attempt=1; attempt<=12; attempt++)); do
    if registry=$(read_private_json "${eureka_url%/}/apps") && \
        jq -e --arg service "${SERVICE_NAME^^}" '
          [.applications.application[]? | select(.name == $service) | .instance[]? |
           select(.status == "UP" and .securePort["@enabled"] == "true" and .securePort["$"] == 443)] | length > 0
        ' >/dev/null <<<"$registry"; then
      registered=true; break
    fi
    echo "Waiting for Eureka registration ($attempt/12)"
    sleep "$poll_seconds"
  done
  [[ "$registered" == true ]] || { echo 'Service was not registered UP with HTTPS/443 in Eureka.' >&2; exit 1; }
fi

if [[ "$SERVICE_NAME" == msvc-gateway ]]; then
  # Server-side registration and Gateway health UP do not prove that Gateway's
  # local Eureka snapshot has fetched Products after an Eureka rollout.
  products_discovered=false
  for ((attempt=1; attempt<=12; attempt++)); do
    if discovery=$(read_private_json "http://localhost:$port/actuator/health") && \
        jq -e '
          .status == "UP" and
          ((.components.discoveryComposite.components.discoveryClient.details.services // []) | index("msvc-products") != null) and
          ((.components.discoveryComposite.components.eureka.details.applications["MSVC-PRODUCTS"] // 0) > 0)
        ' >/dev/null <<<"$discovery"; then
      products_discovered=true; break
    fi
    echo "Waiting for Products in Gateway local discovery ($attempt/12)"
    sleep "$poll_seconds"
  done
  [[ "$products_discovered" == true ]] || {
    echo 'Gateway local discovery does not include Products yet. Eureka registration has not converged.' >&2
    exit 1
  }
  # Exercise real routing, discovery, HTTP/TLS and Products on the new Gateway
  # replica. Health alone cannot catch a first-business-request timeout.
  if ! products=$(read_private_json "http://localhost:$port/api/v1/products") || \
      ! jq -e '.status == 200' >/dev/null <<<"$products"; then
    echo 'Gateway first Products request failed. Review its fallback cause; application health alone is insufficient.' >&2
    exit 1
  fi
  echo 'Gateway first Products request: HTTP 200'
fi

echo "OK: $SERVICE_NAME, revision $revision, application health UP"
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    printf '### Azure deployment: %s\n\n' "$SERVICE_NAME"
    printf -- '- Image: `%s`\n- Revision: `%s`\n- Application health: UP\n' "$image" "$revision"
  } >>"$GITHUB_STEP_SUMMARY"
fi
