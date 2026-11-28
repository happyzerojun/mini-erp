#!/usr/bin/env python3
"""Terraform + LocalStack 실험 실행기. 실제 AWS에는 연결하지 않는다.
전제: Docker 켜짐. 이미지는 hashicorp/terraform:1.9.8, localstack/localstack:3.8.1, amazon/aws-cli:2.17.0.
사용: python3 infra/experiments/run_experiments.py [라운드 수=3]
결과: results/terraform-runs/round<N>.json
"""
import json, re, subprocess, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
INFRA = ROOT / "infra"
TF = INFRA / "terraform"
COMPOSE = ["docker", "compose", "-f", str(INFRA / "docker-compose.terraform.yml")]
NET = "infra_default"
ANSI = re.compile(r"\x1b\[[0-9;]*m")


def run(cmd, check=True):
    t = time.perf_counter()
    p = subprocess.run(cmd, capture_output=True, text=True)
    ms = round((time.perf_counter() - t) * 1000)
    out = ANSI.sub("", p.stdout + p.stderr)
    if check and p.returncode != 0:
        raise RuntimeError(f"{' '.join(cmd)}\n{out[-1500:]}")
    return p.returncode, out, ms


def tf(workdir, *args, check=True):
    return run(COMPOSE + ["run", "--rm", "-w", f"/work/{workdir}", "terraform", *args], check)


def aws(*args):
    return run(["docker", "run", "--rm", "--network", NET, "-e", "AWS_ACCESS_KEY_ID=test", "-e", "AWS_SECRET_ACCESS_KEY=test",
                "-e", "AWS_DEFAULT_REGION=ap-northeast-2", "amazon/aws-cli:2.17.0", "--endpoint-url", "http://localstack:4566", *args])


def summary(out):
    m = re.search(r"Apply complete! Resources: (\d+) added, (\d+) changed, (\d+) destroyed", out)
    if m:
        return tuple(map(int, m.groups()))
    m = re.search(r"Plan: (\d+) to add, (\d+) to change, (\d+) to destroy", out)
    return tuple(map(int, m.groups())) if m else (0, 0, 0)


def wait_localstack():
    for _ in range(90):
        rc, out, _ = run(["curl", "-s", "http://127.0.0.1:4566/_localstack/health"], check=False)
        if '"s3"' in out and ("running" in out or "available" in out):
            return
        time.sleep(1)
    raise RuntimeError("LocalStack 기동 실패")


def round_run(n):
    R = {}
    run(COMPOSE + ["down", "-v"], check=False)
    for env in ("bootstrap", "local", "prod-plan"):
        for f in (TF / "envs" / env).glob(".terraform*"):
            run(["rm", "-rf", str(f)], check=False)
        for f in (TF / "envs" / env).glob("terraform.tfstate*"):
            f.unlink()
    t = time.perf_counter()
    run(COMPOSE + ["up", "-d", "localstack"])
    wait_localstack()
    R["localstack_boot_ms"] = round((time.perf_counter() - t) * 1000)

    # 1. 상태 저장소 부트스트랩
    tf("envs/bootstrap", "init", "-input=false")
    _, out, ms = tf("envs/bootstrap", "apply", "-auto-approve", "-input=false")
    R["bootstrap_apply_ms"], R["bootstrap_added"] = ms, summary(out)[0]

    # 2. local 환경: init → plan → apply → 재plan(변경 없음)
    _, out, ms = tf("envs/local", "init", "-input=false", "-reconfigure")
    R["local_init_ms"] = ms
    _, out, ms = tf("envs/local", "plan", "-input=false")
    R["local_plan_ms"], R["local_plan_add"] = ms, summary(out)[0]
    _, out, ms = tf("envs/local", "apply", "-auto-approve", "-input=false")
    R["local_apply_ms"], R["local_added"] = ms, summary(out)[0]
    rc, out, ms = tf("envs/local", "plan", "-input=false", "-detailed-exitcode", check=False)
    R["replan_exit"], R["replan_ms"] = rc, ms  # 0 = 변경 없음

    # 3. 실제로 만들어졌는지 API로 확인
    _, out, _ = aws("s3api", "get-bucket-versioning", "--bucket", "mini-erp-local-artifacts")
    R["s3_versioning"] = json.loads(out).get("Status")
    _, out, _ = aws("sqs", "list-queues")
    R["sqs_queues"] = sorted(q.split("/")[-1] for q in json.loads(out).get("QueueUrls", []))
    _, out, _ = aws("ec2", "describe-subnets", "--filters", "Name=tag:Project,Values=mini-erp")
    R["subnets"] = len(json.loads(out)["Subnets"])
    _, out, _ = aws("ec2", "describe-security-groups", "--filters", "Name=tag:Project,Values=mini-erp")
    db = [g for g in json.loads(out)["SecurityGroups"] if g["GroupName"].endswith("-db")][0]
    R["db_sg_ingress_cidr_open"] = any(r.get("IpRanges") for r in db["IpPermissions"])
    _, out, _ = aws("s3api", "list-object-versions", "--bucket", "mini-erp-tfstate", "--prefix", "local/")
    R["state_versions"] = len(json.loads(out).get("Versions", []))

    # 4. 드리프트: 콘솔에서 몰래 바꾼 상황
    aws("s3api", "put-bucket-versioning", "--bucket", "mini-erp-local-artifacts", "--versioning-configuration", "Status=Suspended")
    rc, out, ms = tf("envs/local", "plan", "-input=false", "-detailed-exitcode", check=False)
    R["drift1_detected"], R["drift1_plan"] = rc == 2, summary(out)
    _, out, ms = tf("envs/local", "apply", "-auto-approve", "-input=false")
    R["drift1_fix_ms"] = ms
    _, out, _ = aws("s3api", "get-bucket-versioning", "--bucket", "mini-erp-local-artifacts")
    R["drift1_restored"] = json.loads(out).get("Status") == "Enabled"
    _, out, _ = aws("sqs", "get-queue-url", "--queue-name", "mini-erp-local-events")
    aws("sqs", "delete-queue", "--queue-url", json.loads(out)["QueueUrl"])
    rc, out, ms = tf("envs/local", "plan", "-input=false", "-detailed-exitcode", check=False)
    R["drift2_detected"], R["drift2_plan"] = rc == 2, summary(out)
    _, out, ms = tf("envs/local", "apply", "-auto-approve", "-input=false")
    R["drift2_fix_ms"] = ms
    _, out, _ = aws("sqs", "list-queues")
    R["drift2_restored"] = "mini-erp-local-events" in [q.split("/")[-1] for q in json.loads(out).get("QueueUrls", [])]

    # 5. 상태 잠금: 잠금 항목을 직접 넣어 다른 실행이 거부되는지
    lock_id = "mini-erp-tfstate/local/terraform.tfstate"
    info = json.dumps({"ID": "x", "Operation": "OperationTypeApply", "Info": "", "Who": "someone@elsewhere", "Version": "1.9.8", "Created": "2026-11-27T00:00:00Z", "Path": lock_id})
    aws("dynamodb", "put-item", "--table-name", "mini-erp-tflock", "--item",
        json.dumps({"LockID": {"S": lock_id}, "Info": {"S": info}}), "--condition-expression", "attribute_not_exists(LockID)")
    rc, out, ms = tf("envs/local", "plan", "-input=false", "-lock-timeout=0s", check=False)
    R["lock_blocked"] = rc != 0 and "Error acquiring the state lock" in out
    R["lock_error_ms"] = ms
    aws("dynamodb", "delete-item", "--table-name", "mini-erp-tflock", "--key", json.dumps({"LockID": {"S": lock_id}}))
    rc, _, _ = tf("envs/local", "plan", "-input=false", "-detailed-exitcode", check=False)
    R["lock_released_plan_exit"] = rc

    # 6. destroy
    _, out, ms = tf("envs/local", "destroy", "-auto-approve", "-input=false")
    R["destroy_ms"] = ms
    m = re.search(r"Destroy complete! Resources: (\d+) destroyed", out)
    R["destroyed"] = int(m.group(1)) if m else -1
    _, out, _ = aws("sqs", "list-queues")
    R["after_destroy_queues"] = len(json.loads(out).get("QueueUrls", [])) if out.strip() else 0
    _, out, _ = aws("ec2", "describe-vpcs", "--filters", "Name=tag:Project,Values=mini-erp")
    R["after_destroy_vpcs"] = len(json.loads(out)["Vpcs"])

    # 7. prod-plan: 네트워크 없이 plan
    run(["docker", "run", "--rm", "-v", f"{TF}:/work", "-w", "/work/envs/prod-plan", "hashicorp/terraform:1.9.8", "init", "-input=false"])  # 캐시 심볼릭 링크 없이 내려받는다
    rc, out, ms = run(["docker", "run", "--rm", "--network", "none", "-v", f"{TF}:/work", "-w", "/work/envs/prod-plan",
                       "hashicorp/terraform:1.9.8", "plan", "-input=false", "-out=plan.tfplan"], check=False)
    R["prod_plan_offline_exit"], R["prod_plan_ms"], R["prod_plan_summary"] = rc, ms, summary(out)
    rc, out, _ = run(["docker", "run", "--rm", "--network", "none", "-v", f"{TF}:/work", "-w", "/work/envs/prod-plan",
                      "hashicorp/terraform:1.9.8", "show", "-json", "plan.tfplan"], check=False)
    plan = json.loads(out[out.index("{"):])
    changes = plan["resource_changes"]
    types = {}
    for c in changes:
        types[c["type"]] = types.get(c["type"], 0) + 1
    R["prod_plan_types"] = dict(sorted(types.items()))
    R["prod_plan_actions"] = sorted({a for c in changes for a in c["change"]["actions"]})
    billable = ["aws_db_instance", "aws_lb", "aws_ecs_service", "aws_ecs_cluster", "aws_cloudwatch_log_group", "aws_ecr_repository"]
    R["prod_plan_billable"] = {k: types.get(k, 0) for k in billable}
    # 플랜 JSON 정책 검사: 인터넷 경로(0.0.0.0/0 → igw)가 걸린 라우트 테이블은 퍼블릭 하나뿐인가
    internet_routes = [c for c in changes if c["type"] == "aws_route" and c["change"]["after"].get("destination_cidr_block") == "0.0.0.0/0"]
    R["plan_internet_routes"] = len(internet_routes)
    R["plan_db_public"] = [c["change"]["after"].get("publicly_accessible") for c in changes if c["type"] == "aws_db_instance"]
    (INFRA / "terraform/envs/prod-plan/plan.tfplan").unlink(missing_ok=True)

    # 8. 모듈 테스트와 변이(일부러 규칙을 깨면 테스트가 잡는가)
    total = 0
    for m in ("network", "storage", "app"):
        tf(f"modules/{m}", "init", "-backend=false", "-input=false")
        rc, out, ms = tf(f"modules/{m}", "test")
        R[f"test_{m}_ms"] = ms
        mm = re.search(r"Success! (\d+) passed, (\d+) failed", out)
        R[f"test_{m}_passed"] = int(mm.group(1)) if mm else -1
        total += R[f"test_{m}_passed"]
    R["tests_total"] = total
    net = TF / "modules/network/main.tf"
    orig = net.read_text()
    try:
        net.write_text(orig.replace('security_groups = [aws_security_group.app.id]', 'security_groups = [aws_security_group.app.id]\n    cidr_blocks     = ["0.0.0.0/0"]'))
        rc, out, _ = tf("modules/network", "test", check=False)
        R["mutation_db_open_caught"] = rc != 0 and "fail" in out
        mm = re.search(r"Failure! (\d+) passed, (\d+) failed", out)
        R["mutation_db_open_result"] = list(map(int, mm.groups())) if mm else None
    finally:
        net.write_text(orig)
    run(COMPOSE + ["down", "-v"], check=False)
    (ROOT / "results/terraform-runs").mkdir(parents=True, exist_ok=True)
    (ROOT / f"results/terraform-runs/round{n}.json").write_text(json.dumps(R, ensure_ascii=False, indent=1))
    return R


if __name__ == "__main__":
    rounds = int(sys.argv[1]) if len(sys.argv) > 1 else 3
    try:
        for n in range(1, rounds + 1):
            print(f"== 라운드 {n}", flush=True)
            r = round_run(n)
            print(json.dumps({k: r[k] for k in ("local_added", "local_apply_ms", "replan_exit", "drift1_detected", "drift2_detected", "lock_blocked", "destroyed", "prod_plan_summary", "tests_total", "mutation_db_open_caught")}, ensure_ascii=False), flush=True)
    finally:
        run(COMPOSE + ["down", "-v"], check=False)
