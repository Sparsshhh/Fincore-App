#!/bin/bash
# Container health check: ask the app's own health endpoint (which includes the database connection).
# Uses bash's /dev/tcp so the image needs no curl or wget.
exec 3<>/dev/tcp/127.0.0.1/${PORT:-8080} || exit 1
printf 'GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
grep -q '"status":"UP"' <&3
