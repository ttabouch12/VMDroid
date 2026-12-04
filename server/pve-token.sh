#!/bin/bash
# Runs on the Proxmox host. Gives the VMDroid container a Proxmox API token that can only read the host's free
# resources and change this one container's RAM, CPU cores and disk size (VMDroid app: Settings > Resources).
#   bash server/pve-token.sh [CTID]
set -e
CTID=${1:-200}
NODE=$(hostname)
STOR=$(pct config "$CTID" | sed -n 's/^rootfs: \([^:]*\):.*/\1/p')
HOSTIP=$(hostname -I | awk '{print $1}')
pveum role add VMDroidRes -privs "VM.Audit VM.Config.CPU VM.Config.Memory VM.Config.Disk Sys.Audit Datastore.Audit Datastore.AllocateSpace" 2>/dev/null \
  || pveum role modify VMDroidRes -privs "VM.Audit VM.Config.CPU VM.Config.Memory VM.Config.Disk Sys.Audit Datastore.Audit Datastore.AllocateSpace"
pveum user add vmdroid@pve --comment "VMDroid resource control" 2>/dev/null || true
pveum user token remove vmdroid@pve res 2>/dev/null || true
SECRET=$(pveum user token add vmdroid@pve res --privsep 0 --output-format json | python3 -c 'import json,sys;print(json.load(sys.stdin)["value"])')
pveum acl modify "/vms/$CTID" -user vmdroid@pve -role VMDroidRes
pveum acl modify "/nodes/$NODE" -user vmdroid@pve -role VMDroidRes
pveum acl modify "/storage/$STOR" -user vmdroid@pve -role VMDroidRes
python3 - "$NODE" "$CTID" "$STOR" "$HOSTIP" "$SECRET" > /tmp/pve-token.json <<'PY'
import json, sys
n, ct, st, ip, sec = sys.argv[1:]
print(json.dumps({"host": ip, "node": n, "ctid": int(ct), "storage": st, "token": f"vmdroid@pve!res={sec}", "ca": "/etc/vmdroid/pve-ca.pem"}))
PY
pct exec "$CTID" -- mkdir -p /etc/vmdroid
pct push "$CTID" /tmp/pve-token.json /etc/vmdroid/pve-token.json --perms 600
pct push "$CTID" /etc/pve/pve-root-ca.pem /etc/vmdroid/pve-ca.pem --perms 644
rm -f /tmp/pve-token.json
echo "VMDroid resource token ready (node $NODE, container $CTID, storage $STOR)"
