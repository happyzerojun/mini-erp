# 런북 2: 프로세스가 OOM 으로 죽는다 / 메모리 상한이 걸렸다

## 증상 구분

| 증상 | 의미 |
|---|---|
| journal: `A process of this unit has been killed by the OOM killer`, `Failed with result 'oom-kill'` | cgroup 메모리 상한(MemoryMax)에서 커널이 프로세스를 죽였다 |
| `systemctl status`: `Result=oom-kill`, `failed` (재시작 5회 뒤) | 재시작도 같은 이유로 계속 죽어 시작 제한에 걸렸다 |
| 죽지는 않는데 느리다 | 상한에 닿아 회수(reclaim)와 스왑이 일어나는 중이다(아래 실측 A) |

## 진단

```bash
systemctl status erp --no-pager | head -12
journalctl -u erp --no-pager -o short-iso | grep -iE "oom|killed|Failed with result"
dmesg | grep -iE "out of memory|oom-kill|Killed process"          # Memory cgroup out of memory: Killed process 41330 (java) ... anon-rss:295972kB
cg=/sys/fs/cgroup$(systemctl show -p ControlGroup --value erp)
cat $cg/memory.events      # max: 상한에 닿은 횟수, oom_kill: 죽은 횟수
cat $cg/memory.max $cg/memory.current $cg/memory.swap.current
systemctl show erp -p MemoryMax -p MemorySwapMax -p ExecStart
```

`dmesg` 의 `constraint=CONSTRAINT_MEMCG` 는 호스트 전체 메모리 부족이 아니라 cgroup 상한 때문이라는 표시다.

## 복구

```bash
# 원인 확인: 상한(MemoryMax)이 JVM 힙(-Xmx) + 메타스페이스 + 스레드 스택 + 네이티브보다 작다
systemctl edit erp            # MemoryMax 를 올리거나 -Xmx 를 낮춘다
systemctl reset-failed erp && systemctl restart erp
```

## 실측(`results/drill_oom.txt`, `drill_oom_B_after_unit_fix.txt`)

| 설정 | 결과 |
|---|---|
| A. MemoryMax=300M, 힙 512M 사전 할당, 스왑 제한 없음 | 죽지 않았다. `memory.events` 의 `max` 가 3,175 번 올라가고 `memory.swap.current` 가 약 443MB 였다. 응답은 3~7ms(유휴). 조용히 스왑에 의존하는 상태다 |
| B. A + `MemorySwapMax=0` | 기동 직후 OOM kill 반복. 재시작 5회 뒤 `failed (Result=oom-kill)`. `dmesg` 에 `Memory cgroup out of memory: Killed process ... (java)` |
| 복구 | 설정 제거 후 4.7초 만에 정상 |

교훈: `MemoryMax` 만 두면 OOM kill 이 아니라 스왑으로 버틴다. 의도한 동작이 "죽이기"라면 `MemorySwapMax=0` 이 필요하고, "스왑 없이 상한 이하로 동작"이 목표라면 JVM 힙을 상한보다 충분히 작게 잡아야 한다.

## 예방

- `-Xmx` 는 `MemoryMax` 의 60~70% 이하로(이번 시험의 정상 설정은 -Xmx512m, MemoryMax=700M. 비율 자체를 검증한 것은 아니다).
- `memory.events` 의 `max` 증가를 지표로 본다(알림 후보).
- 유닛의 `StartLimitIntervalSec`/`StartLimitBurst` 는 반드시 `[Unit]` 섹션에 둔다([Service] 에 두면 무시되어 재시작이 무한 반복된다. 이번 시험에서 26회 반복 확인).
