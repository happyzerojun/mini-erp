# 런북 4: 디스크가 가득 찼다 / 지웠는데 공간이 안 돌아온다

## 진단 순서

```bash
df -h                       # 어느 마운트가 100% 인가
df -i                       # inode 가 소진된 것은 아닌가(공간은 남았는데 쓰기 실패)
du -xh --max-depth=2 /var/log | sort -rh | head      # 무엇이 큰가
lsof +L1                    # 링크 수 0(삭제됨)인데 열려 있는 파일 = 공간을 쥐고 있는 범인
journalctl --disk-usage ; journalctl --vacuum-size=200M   # 저널도 후보
```

## 실측 1: 삭제했는데 공간이 안 돌아온다(`results/drill_disk.txt`)

20MB tmpfs 에 15MB 파일을 만들고 프로세스가 열어 둔 채 `rm` 했다.

| 시점 | df | du |
|---|---|---|
| rm 전 | used 16M, avail 5.0M (76%) | |
| rm 후 | used 16M, avail 5.0M (76%) 그대로 | 8.0K (df 와 du 가 어긋남) |
| `lsof +L1` | `sleep 12773 ... NLINK 0 ... /var/log/erp/big.log (deleted)` | |
| 프로세스 종료 후 | used 8.0K, avail 20M (1%) | |

복구: 파일을 쥐고 있는 프로세스를 재시작/종료한다. 재시작할 수 없으면 `: > /proc/<PID>/fd/<N>` 로 비운다.

## 실측 2: 가득 찬 경우

`/var/log/erp`(20MB tmpfs)를 가득 채우자(`use% 100`, avail 0) 이 앱은 응답을 유지했다(헬스 UP), 가득 찬 상태에서 재시작도 4.7초에 성공했다. 앱 로그는 stdout → journald 로도 나가고 이 앱은 로그가 적어서 영향이 없었다. 다만 `app.log` 는 4,651바이트에서 더 늘지 않았고 journal 에는 디스크 오류 줄이 없었다. 파일 로그가 조용히 유실될 수 있다는 뜻이다(이 앱의 로그 쓰기 실패는 확인하지 못했다. 원인 미확인).

복구: 큰 파일 삭제, `logrotate -f`.

## 막힌 점

`logrotate -f` 가 `parent directory has insecure permissions (It's world writable or writable by group which is not "root")` 로 거절했다. tmpfs 마운트가 기본 권한 1777 이라서다. logrotate 설정에 `su erp erp` 를 추가했고, 마운트 때 `mode=0750` 으로 만드는 것이 맞다.

## 예방

- 로그는 logrotate(크기/일 단위)와 `journald` 용량 제한(`SystemMaxUse`)을 둔다.
- 로그 파티션을 시스템 파티션과 분리한다.
- `df`/`du` 불일치 시 `lsof +L1` 부터 확인한다.
