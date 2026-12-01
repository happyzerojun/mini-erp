import json, sys
from . import registry
cmd = sys.argv[1] if len(sys.argv) > 1 else "show"
if cmd == "show": print(json.dumps(registry.read(), indent=1, ensure_ascii=False))
elif cmd == "register": print(json.dumps(registry.register(sys.argv[2]), indent=1))
elif cmd == "rollback": print(json.dumps(registry.rollback(), indent=1))
elif cmd == "verify": print(registry.verify(sys.argv[2]))
else: sys.exit("사용: show | register <버전> | rollback | verify <버전>")
