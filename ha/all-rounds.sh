#!/bin/bash
cd "$(dirname "$0")"
for n in 2 3; do ./reset.sh > /dev/null; ./round.sh r$n-async pg1 pg2 > /dev/null; done
for n in 1 2 3; do ./reset.sh sync > /dev/null; ./round.sh s$n-sync pg1 pg2 > /dev/null; done
./reset.sh > /dev/null; ./round.sh a1-app1down app1 pg1 > /dev/null
echo ALLDONE > results/all-rounds.done
