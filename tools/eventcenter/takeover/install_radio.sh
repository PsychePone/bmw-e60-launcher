#!/bin/sh
# Wgranie przejęcia ekranów KSW na radio (docs/09 sekcja 0): launcher → kopie oryginałów → EventCenter-E60 v4 + BTSuite-E60 → restart.
# Użycie (Git Bash, z katalogu repo):  sh tools/eventcenter/takeover/install_radio.sh [IP:port]      powrót:  ... rollback
# Wymaga roota adb (radio: adbd jako root) i APK w oldApks/takeover (poza gitem).
set -eu
export MSYS_NO_PATHCONV=1
S=${1:-IP_RADIA:5555}
A="adb -s $S"
D=oldApks/takeover

if [ "${2:-}" = "rollback" ] || [ "${1:-}" = "rollback" ]; then
  [ "${1:-}" = "rollback" ] && A="adb -s IP_RADIA:5555"
  $A remount
  $A shell 'for p in EventCenter BTSuite; do cp /data/local/tmp/$p.orig.apk /product/app/$p/$p.apk && chmod 644 /product/app/$p/$p.apk && chcon u:object_r:system_file:s0 /product/app/$p/$p.apk; rm -rf /product/app/$p/oat; done; sync; sha256sum /product/app/EventCenter/EventCenter.apk /product/app/BTSuite/BTSuite.apk'
  echo "Oryginały z powrotem (EventCenter 42dd5a93…, BTSuite 8da4930d…) – teraz restart radia."
  exit 0
fi

echo "1/4 launcher"; $A install -r $D/launcher-arm64.apk
$A shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
echo "2/4 kopie oryginałów (EventCenter fabryczny jest już w /data/local/tmp/EventCenter.orig.apk)"
$A shell 'cp -n /product/app/BTSuite/BTSuite.apk /data/local/tmp/BTSuite.orig.apk; sha256sum /data/local/tmp/EventCenter.orig.apk /data/local/tmp/BTSuite.orig.apk'
echo "3/4 push (WiFi ~2 x 2,5 min)"
$A push $D/EventCenter-E60-v4.apk /data/local/tmp/EventCenter-E60-v4.apk
$A push $D/BTSuite-E60.apk /data/local/tmp/BTSuite-E60.apk
echo "4/4 podmiana"
$A remount
$A shell 'cp /data/local/tmp/EventCenter-E60-v4.apk /product/app/EventCenter/EventCenter.apk && cp /data/local/tmp/BTSuite-E60.apk /product/app/BTSuite/BTSuite.apk && for p in EventCenter BTSuite; do chmod 644 /product/app/$p/$p.apk; chcon u:object_r:system_file:s0 /product/app/$p/$p.apk; rm -rf /product/app/$p/oat; done; sync; sha256sum /product/app/EventCenter/EventCenter.apk /product/app/BTSuite/BTSuite.apk'
echo "Oczekiwane: EventCenter fc7e9653…, BTSuite ab73b748…  →  restart radia (przycisk Reboot Radio)."
