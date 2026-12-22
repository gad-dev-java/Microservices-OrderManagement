"""Validate every generated CloudFormation IAM document without creating IAM resources.

Replace deployment-time intrinsics with representative ARNs for static IAM validation.
This checks policy syntax and findings; it does not prove real IAM/SCP access at deployment.
"""
import json
from pathlib import Path
import subprocess
import sys
import yaml

ROOT = Path(__file__).resolve().parents[2]
REGION = 'us-east-2'


def aws(*args):
    result = subprocess.run(['aws', *args, '--region', REGION, '--output', 'json', '--no-cli-pager'],
                            text=True, capture_output=True)
    if result.returncode:
        raise RuntimeError(result.stderr.strip())
    return json.loads(result.stdout)


def main():
    account = aws('sts', 'get-caller-identity')['Account']
    if not account.endswith('4466'):
        raise RuntimeError('Active account is not the selected lab account ending in 4466.')
    template = yaml.safe_load((ROOT / 'infra/aws/foundation.yaml').read_text(encoding='utf-8'))
    directory = ROOT / 'runtime/aws/validation'
    directory.mkdir(parents=True, exist_ok=True)
    values = {'AWS::AccountId': account, 'AWS::Partition': 'aws', 'AWS::Region': REGION,
              'AWS::StackName': 'om-lab-foundation'}
    for name, item in template['Resources'].items():
        if item['Type'] == 'AWS::SecretsManager::Secret':
            values[name] = f'arn:aws:secretsmanager:{REGION}:{account}:secret:om-lab-{name}-Ab1234'

    def resolve(node):
        if isinstance(node, list):
            return [resolve(x) for x in node]
        if not isinstance(node, dict):
            return node
        if 'Ref' in node:
            return values[node['Ref']]
        if 'Fn::Sub' in node:
            value = node['Fn::Sub']
            for name, replacement in values.items():
                value = value.replace('${' + name + '}', replacement)
            if '${' in value:
                raise ValueError('Unresolved policy substitution')
            return value
        if node.get('Fn::GetAtt') == ['AppLogs', 'Arn']:
            return f'arn:aws:logs:{REGION}:{account}:log-group:/ecs/om-lab-foundation:*'
        return {k: resolve(v) for k, v in node.items()}

    reports = []
    for name, resource in template['Resources'].items():
        if resource['Type'] != 'AWS::IAM::Role':
            continue
        props = resource['Properties']
        docs = [(name + '-trust', props['AssumeRolePolicyDocument'], 'RESOURCE_POLICY')]
        docs += [(name + '-' + p['PolicyName'], p['PolicyDocument'], 'IDENTITY_POLICY') for p in props.get('Policies', [])]
        for label, doc, policy_type in docs:
            resolved = resolve(doc)
            path = directory / (label + '.json')
            path.write_text(json.dumps(resolved), encoding='utf-8')
            args = ['accessanalyzer', 'validate-policy', '--policy-document', 'file://' + str(path),
                    '--policy-type', policy_type]
            if policy_type == 'RESOURCE_POLICY':
                args += ['--validate-policy-resource-type', 'AWS::IAM::AssumeRolePolicyDocument']
            result = aws(*args)
            reports.append({'policy': label, 'findings': result['findings']})
            print(label + ': ' + str(len(result['findings'])) + ' findings')
    (directory / 'iam-findings.json').write_text(json.dumps(reports, indent=2), encoding='utf-8')
    if any(r['findings'] for r in reports):
        print('Inspect runtime/aws/validation/iam-findings.json before deployment.', file=sys.stderr)
        return 1
    print(f'{len(reports)} IAM documents validated; no findings. Representative ARNs only, not an effective-permissions test.')
    return 0


if __name__ == '__main__':
    sys.exit(main())
