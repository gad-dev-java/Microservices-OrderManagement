"""Build the current sources, run the isolated Docker E2E stack, always clean it up."""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
SERVICES = ("config-server", "eureka-server", "msvc-customer", "msvc-products",
            "msvc-orders", "msvc-details-order", "msvc-oauth", "msvc-gateway")


class E2ERun:
    def __init__(self, args):
        self.args = args
        self.run_id = uuid.uuid4().hex[:12]
        self.project = "om-e2e-" + self.run_id
        self.runtime = HERE / ".runtime" / self.run_id
        self.reports = HERE / "reports" / self.run_id
        self.env_file = self.runtime / ".env"
        self.runtime.mkdir(parents=True)
        self.reports.mkdir(parents=True)
        self.sensitive = []
        self.values = {}
        self.compose = ["docker", "compose", "--env-file", str(self.env_file),
                        "--project-name", self.project, "-f", str(HERE / "compose.yaml")]

    def redact(self, text):
        for value in self.sensitive:
            text = text.replace(value, "[REDACTED]")
        text = re.sub(r"eyJ[\w-]+\.[\w-]+\.[\w-]+", "[TOKEN REDACTED]", text)
        text = re.sub(r"\$2[aby]\$\d{2}\$[./A-Za-z0-9]{53}", "[PASSWORD HASH REDACTED]", text)
        return re.sub(r"(?i)(Authorization[\s:=]+(?:Basic|Bearer)\s+)[^\s,\"}]+", r"\1[REDACTED]", text)

    def command(self, arguments, log_name, *, cwd=ROOT, timeout=600, stdin=None, check=True):
        raw = self.runtime / (log_name + ".raw.log")
        result = None
        try:
            with raw.open("wb") as output:
                environment = os.environ.copy()
                if arguments[:2] == ["docker", "compose"]:
                    # Shell variables take precedence over --env-file in Compose.
                    # Always use generated credentials/paths, even in a developer shell.
                    for name in ("E2E_RUN_ID", "E2E_REPORT_DIR", "E2E_DB_PASSWORD", "E2E_ADMIN_EMAIL",
                                 "E2E_ADMIN_PASSWORD", "E2E_CUSTOMER_EMAIL", "E2E_CUSTOMER_PASSWORD",
                                 "OAUTH_CLIENT_SECRET", "OAUTH_PUBLIC_KEY", "OAUTH_PRIVATE_KEY"):
                        environment.pop(name, None)
                    environment.update(self.values)
                result = subprocess.run(arguments, cwd=cwd, input=stdin, stdout=output,
                                        stderr=subprocess.STDOUT, timeout=timeout, check=False, env=environment)
        finally:
            if raw.exists():
                content = self.redact(raw.read_text(encoding="utf-8", errors="replace"))
                (self.reports / (log_name + ".log")).write_text(content, encoding="utf-8")
        if check and result.returncode:
            raise RuntimeError(f"{log_name} failed (exit {result.returncode}); see {self.reports / (log_name + '.log')}")
        return result.returncode

    def prepare(self):
        if not shutil.which("docker"):
            raise RuntimeError("Docker Desktop/Engine with Compose v2 is required")
        java = Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java") if os.environ.get("JAVA_HOME") else shutil.which("java")
        if not java:
            raise RuntimeError("JDK 21 is required")
        result = subprocess.run([str(java), "-version"], capture_output=True, text=True, check=False)
        if result.returncode or not re.search(r'version\s+"21(?:\.|"|-)', result.stdout + result.stderr):
            raise RuntimeError("Configure JDK 21 in JAVA_HOME/PATH")
        self.command(["docker", "info", "--format", "{{.ServerVersion}}"], "docker-version", timeout=30)
        self.command([str(java), str(HERE / "PrepareEnvironment.java"), str(self.env_file),
                      str(self.reports), self.run_id], "prepare", timeout=60)
        values = dict(line.split("=", 1) for line in self.env_file.read_text().splitlines())
        self.values = values
        self.sensitive = sorted((value for key, value in values.items()
                                 if key.endswith(("PASSWORD", "SECRET", "KEY"))), key=len, reverse=True)
        # GitHub must process mask commands before future output; local execution prints no keys.
        if os.environ.get("GITHUB_ACTIONS") == "true":
            for value in self.sensitive:
                print("::add-mask::" + value, flush=True)
        (self.reports / "prepare.log").write_text("Prepared isolated credentials and keys.\n")
        (self.runtime / "project.json").write_text(json.dumps({"project": self.project}))
        self.command(self.compose + ["config", "--quiet"], "compose-validation", timeout=30)

    def build_service(self, service):
        print("Packaging " + service, flush=True)
        arguments = ["cmd.exe", "/d", "/c", "mvnw.cmd"] if os.name == "nt" else ["bash", "./mvnw"]
        arguments += ["--batch-mode", "--no-transfer-progress", "-DskipTests"]
        repository = self.args.maven_repo or os.environ.get("E2E_MAVEN_REPO")
        if repository:
            arguments.append("-Dmaven.repo.local=" + repository)
        arguments.append("package")
        self.command(arguments, "build-" + service, cwd=ROOT / service, timeout=600)

    def build(self):
        if not self.args.skip_build:
            with ThreadPoolExecutor(max_workers=2) as executor:
                futures = [executor.submit(self.build_service, service) for service in SERVICES]
                for future in as_completed(futures):
                    future.result()
        for service in SERVICES:
            if len(list((ROOT / service / "target").glob("*.jar"))) != 1:
                raise RuntimeError(f"Expected exactly one built JAR for {service}")
        print("Building isolated service images", flush=True)
        self.command(self.compose + ["build", *SERVICES], "docker-build", timeout=900)

    def execute(self):
        print("Waiting for the eight services, PostgreSQL and Redis", flush=True)
        self.command(self.compose + ["up", "--detach", "--wait", "--wait-timeout", str(self.args.timeout),
                                     "postgres", "redis", *SERVICES],
                     "compose-up", timeout=self.args.timeout + 90)
        self.command(self.compose + ["exec", "-T", "postgres", "psql", "-U", "postgres",
                                     "-d", "msvc-customers", "-v", "ON_ERROR_STOP=1"],
                     "seed-admin", stdin=(HERE / "sql/seed-admin.sql").read_bytes(), timeout=30)
        print("Executing real OAuth / Gateway / order journey", flush=True)
        code = self.command(self.compose + ["run", "--rm", "--no-deps", "e2e"], "journey",
                            timeout=600, check=False)
        print((self.reports / "journey.log").read_text(encoding="utf-8"), flush=True)
        if code:
            raise RuntimeError("The E2E journey failed; inspect junit.xml and journey.log")

    def cleanup(self):
        if not self.env_file.exists():
            return True
        try:
            self.command(self.compose + ["logs", "--no-color", "--timestamps"], "services", timeout=45, check=False)
        except Exception:
            print("Log collection failed; continuing with Compose cleanup", file=sys.stderr, flush=True)
        print("Removing only the isolated Compose project " + self.project, flush=True)
        result = self.command(self.compose + ["down", "--volumes", "--remove-orphans", "--rmi", "local", "--timeout", "10"],
                              "cleanup", timeout=90, check=False)
        if result == 0:
            self.env_file.unlink()
        return result == 0

    def failure_report(self, message):
        suite = ET.Element("testsuite", name="e2e-infrastructure", tests="1", failures="1")
        case = ET.SubElement(suite, "testcase", name="Build, startup or cleanup")
        ET.SubElement(case, "failure", message=self.redact(message)).text = self.redact(message)
        ET.ElementTree(suite).write(self.reports / "infrastructure.xml", encoding="utf-8", xml_declaration=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--skip-build", action="store_true", help="Reuse already packaged JARs; images are still built")
    parser.add_argument("--timeout", type=int, default=360, help="Compose startup deadline, in seconds")
    parser.add_argument("--maven-repo", help="Optional Maven local repository path")
    args = parser.parse_args()
    if not 60 <= args.timeout <= 900:
        parser.error("--timeout must be between 60 and 900")
    run = E2ERun(args)
    print("Isolated E2E project: " + run.project, flush=True)
    success = False
    try:
        run.prepare()
        run.build()
        run.execute()
        success = True
    except (Exception, KeyboardInterrupt) as error:
        message = run.redact(str(error) or "E2E interrupted")
        run.failure_report(message)
        print("E2E failed: " + message, file=sys.stderr, flush=True)
    finally:
        try:
            if not run.cleanup():
                raise RuntimeError("Compose cleanup failed; retry the scoped cleanup recorded in cleanup.log")
        except (Exception, KeyboardInterrupt) as error:
            success = False
            message = run.redact(str(error))
            run.failure_report(message)
            print("Cleanup failed: " + message, file=sys.stderr, flush=True)
        print("E2E reports: " + str(run.reports), flush=True)
        summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary_path:
            summary = run.reports / "summary.json"
            lines = ["## E2E Order Management", "", "Result: " + ("PASS" if success else "FAIL"), ""]
            if summary.exists():
                for item in json.loads(summary.read_text())["steps"]:
                    lines.append(("- FAIL: " if item["failure"] else "- PASS: ") + item["name"])
            with Path(summary_path).open("a", encoding="utf-8") as output:
                output.write("\n".join(lines) + "\n")
    return 0 if success else 1


if __name__ == "__main__":
    if hasattr(signal, "SIGTERM"):
        def interrupted(_signum, _frame):
            raise KeyboardInterrupt()
        signal.signal(signal.SIGTERM, interrupted)
    raise SystemExit(main())
