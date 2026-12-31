#!/usr/bin/env bash
# Local servers for the instrumented tests; the emulator reaches them as 10.0.2.2. They listen on 127.0.0.1 only.
# Usage: servers.sh start|nextcloud|stop
# "nextcloud" adds a real Nextcloud, which takes about a minute and a 1 GB image.
# Needs: podman, ssh-keygen, openssl, and an rclone with the "serve" commands (RCLONE=path).
# Without running servers the tests that need them are skipped.
set -euo pipefail
work="${SYNCPIPIT_TEST_DIR:-${TMPDIR:-/tmp}/syncpipit-servers}"
rclone="${RCLONE:-$HOME/.cache/syncpipit-toolchain/bin/rclone}"
samba=syncpipit-test-samba
proftpd=syncpipit-test-proftpd
nextcloud=syncpipit-test-nextcloud

stop() {
  podman rm -f -t 1 "$samba" "$proftpd" "$nextcloud" >/dev/null 2>&1 || true
  if [ -f "$work/pids" ]; then
    while read -r pid; do kill "$pid" 2>/dev/null || true; done < "$work/pids"
  fi
  rm -rf "$work"
}

serve() { # name kind port args...
  local name="$1" kind="$2" port="$3"; shift 3
  mkdir -p "$work/data/$name"
  RCLONE_CONFIG=/dev/null "$rclone" serve "$kind" "$work/data/$name" --addr "127.0.0.1:$port" "$@" >"$work/$name.log" 2>&1 &
  echo $! >> "$work/pids"
}

start() {
  stop
  mkdir -p "$work"
  for id in a b; do
    ssh-keygen -q -t ed25519 -N '' -C test -f "$work/host_$id"
    # Like the certificate of a typical NAS: self-signed, and it does not name the address.
    openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=nas" -addext "subjectAltName=DNS:nas" \
      -keyout "$work/tls_$id.key" -out "$work/tls_$id.pem" 2>/dev/null
  done
  local login=(--user me --pass pw)
  serve sftp sftp 18022 "${login[@]}" --key "$work/host_a"
  serve sftp_b sftp 18023 "${login[@]}" --key "$work/host_b"
  serve ftp ftp 18021 "${login[@]}" --passive-port 30100-30199
  serve webdav webdav 18080 "${login[@]}"
  serve webdavs webdav 18443 "${login[@]}" --cert "$work/tls_a.pem" --key "$work/tls_a.key"
  serve webdavs_b webdav 18444 "${login[@]}" --cert "$work/tls_b.pem" --key "$work/tls_b.key"
  mkdir -p "$work/data/s3/bucket" "$work/data/sftp/huge"
  (cd "$work/data/sftp/huge" && for i in $(seq 100); do mkdir "$i" && (cd "$i" && seq -f 'IMG_20260101_%06g.jpg' 1000 | xargs touch); done)
  serve s3 s3 18900 --auth-key accesskey,secretkey

  # rclone's FTP server lacks usable TLS and cannot set times.
  mkdir -p "$work/ftp"
  cp "$work/tls_a.pem" "$work/tls_a.key" "$work/ftp/"
  cat > "$work/ftp/proftpd.conf" <<'CONF'
LoadModule mod_tls.c
ServerName test
ServerType standalone
Port 18121
DefaultServer on
UseIPv6 off
RequireValidShell off
PassivePorts 30300 30329
ScoreboardFile none
DelayEngine off
<Global>
AllowOverwrite on
TLSEngine on
TLSRequired on
TLSRSACertificateFile /ftp/tls_a.pem
TLSRSACertificateKeyFile /ftp/tls_a.key
</Global>
<VirtualHost 0.0.0.0>
Port 18990
PassivePorts 30300 30329
TLSOptions UseImplicitSSL
</VirtualHost>
CONF
  podman run -d --rm --name "$proftpd" -p 127.0.0.1:18121:18121 -p 127.0.0.1:18990:18990 -p 127.0.0.1:30300-30329:30300-30329 --security-opt label=disable \
    -v "$work/ftp:/ftp:ro" --entrypoint sh docker.io/library/alpine:3 \
    -c 'apk add -q --no-cache proftpd proftpd-mod_tls && mkdir -p /run/proftpd && adduser -D me && echo me:pw | chpasswd 2>/dev/null && exec proftpd -n -c /ftp/proftpd.conf' >/dev/null

  mkdir -p "$work/smb/media" "$work/smb/secret" "$work/smb/public"
  cat > "$work/smb.conf" <<'CONF'
[global]
server min protocol = SMB2
map to guest = Bad User
log level = 0
disable netbios = yes
[media]
path = /srv/media
read only = no
force user = root
[secret]
path = /srv/secret
read only = no
force user = root
smb encrypt = required
[public]
path = /srv/public
read only = no
guest ok = yes
force user = root
CONF
  podman run -d --rm --name "$samba" -p 127.0.0.1:18445:445 --security-opt label=disable \
    -v "$work/smb:/srv" -v "$work/smb.conf:/etc/samba/test.conf:ro" --entrypoint sh docker.io/dockurr/samba:latest \
    -c 'adduser -D me; printf "pw\npw\n" | smbpasswd -c /etc/samba/test.conf -a -s me; exec smbd -F --no-process-group -s /etc/samba/test.conf' >/dev/null
  for port in 18022 18023 18021 18080 18443 18444 18900 18445; do
    for _ in $(seq 50); do (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null && continue 2; sleep 0.2; done
    echo "nothing answers on port $port, see $work" >&2
    exit 1
  done
  for _ in $(seq 100); do podman exec "$proftpd" pidof proftpd >/dev/null 2>&1 && break; sleep 0.3; done
  echo "servers are ready, files in $work"
}

start_nextcloud() {
  podman rm -f -t 1 "$nextcloud" >/dev/null 2>&1 || true
  podman run -d --rm --name "$nextcloud" -p 127.0.0.1:18081:80 -e SQLITE_DATABASE=nc -e NEXTCLOUD_TRUSTED_DOMAINS="10.0.2.2 10.0.2.2:18081" \
    -e NEXTCLOUD_ADMIN_USER=admin -e NEXTCLOUD_ADMIN_PASSWORD=Admin-Horse-1 docker.io/library/nextcloud:stable-apache >/dev/null
  occ() { podman exec -u www-data -e OC_PASS=Correct-Horse-1 "$nextcloud" php occ "$@"; }
  for _ in $(seq 120); do occ status 2>/dev/null | grep -q "installed: true" && break; sleep 1; done
  # The installer may still hold the database for a moment.
  for _ in $(seq 10); do
    occ user:info me >/dev/null 2>&1 && return
    occ user:add --password-from-env me || sleep 2
  done
  return 1
}

case "${1:-}" in
  start) start ;;
  nextcloud) start_nextcloud ;;
  stop) stop ;;
  *) echo "usage: $0 start|nextcloud|stop" >&2; exit 2 ;;
esac
