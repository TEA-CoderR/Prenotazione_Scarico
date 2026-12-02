#!/usr/bin/env bash
# Off-site copy of the nightly database dumps on the company's Synology NAS (no extra cost).
# The server's ./backups folder is lost with the server; the NAS fetches it every night.
#
# On the server, once:   sudo ./deploy/backup-to-nas.sh "<public key of the NAS>"
#   Creates the user «nasbackup» that can only READ /opt/prenotazione-scarico/backups over rsync
#   (no shell, no other folder, cannot delete or write anything on the server).
#
# On the Synology (DSM), once:
#   1. Control Panel → Terminal & SNMP → enable SSH; log in as an administrator and run
#        ssh-keygen -t ed25519 -N "" -f ~/.ssh/prenota_backup && cat ~/.ssh/prenota_backup.pub
#      and pass that line to this script on the server.
#   2. Control Panel → Task Scheduler → Create → Scheduled Task → User-defined script, daily 07:00, user root:
#        rsync -a -e "ssh -i /root/.ssh/prenota_backup -o StrictHostKeyChecking=accept-new" \
#          nasbackup@<server>:/ /volume1/Backup/prenota/
#      (copy the key to /root/.ssh/ first, or use the administrator's path). Tick «Send run details by e-mail».
#   3. Once a month: restore the newest dump into the test platform to prove it works:
#        docker compose -p scarico-staging exec -T db pg_restore -U scarico -d scarico --clean < scarico-YYYY-MM-DD.dump
set -euo pipefail
KEY="${1:?usage: sudo ./deploy/backup-to-nas.sh \"ssh-ed25519 AAAA... nas\"}"
DIR="$(cd "$(dirname "$0")/.." && pwd)/backups"
RRSYNC=$(command -v rrsync || ls /usr/share/doc/rsync/scripts/rrsync 2>/dev/null || true)
[ -n "$RRSYNC" ] || { apt-get install -y rsync >/dev/null; RRSYNC=$(command -v rrsync || echo /usr/share/doc/rsync/scripts/rrsync); }
chmod +x "$RRSYNC" 2>/dev/null || true

mkdir -p "$DIR"
id nasbackup >/dev/null 2>&1 || useradd --system --create-home --shell /bin/sh nasbackup
install -d -m 700 -o nasbackup -g nasbackup ~nasbackup/.ssh
echo "command=\"$RRSYNC -ro $DIR\",no-pty,no-port-forwarding,no-agent-forwarding,no-X11-forwarding $KEY" > ~nasbackup/.ssh/authorized_keys
chown nasbackup:nasbackup ~nasbackup/.ssh/authorized_keys && chmod 600 ~nasbackup/.ssh/authorized_keys
# The dumps are written by the backup container as root: let nasbackup read them.
setfacl -R -m u:nasbackup:rX -d -m u:nasbackup:rX "$DIR" 2>/dev/null || { apt-get install -y acl >/dev/null; setfacl -R -m u:nasbackup:rX -d -m u:nasbackup:rX "$DIR"; }
echo "Ready: the NAS can now read $DIR (read-only) as nasbackup@$(hostname -f)."
