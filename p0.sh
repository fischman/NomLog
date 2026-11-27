#!/bin/sh
# Port-0 case
nc -lv 127.0.0.1 0 >nc.out 2>nc.err &
sleep 1
P=$(awk '/Listening/{print $NF}' nc.err)
echo "reported port: $P"
echo hi | nc -N -w3 127.0.0.1 "$P"; echo "client rc=$?"
cat nc.out
kill %1 2>/dev/null

# Control: explicit port
nc -l 127.0.0.1 5000 >ctl.out &
sleep 1
echo hi | nc -N -w3 127.0.0.1 5000; echo "control rc=$?"
cat ctl.out
kill %1 2>/dev/null
