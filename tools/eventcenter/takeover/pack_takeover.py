"""Skład łatek E60 (Takeover): oryginalny APK + zmienione classes*.dex z przebudowy apktool + pomocnik jako kolejny dex,
zipalign, podpis kluczem platformy AOSP (oryginały podpisane tym samym, c8a2e9bc…)."""
import zipfile, subprocess, os, sys, re
BT = r"C:\Users\<user>\AppData\Local\Android\Sdk\build-tools\36.0.0"
K = r"C:\Users\<user>\AppData\Local\Temp\claude\c09e8d0364487fe6\b75255f0-e9bd-41e2-a6b2-0df953659980\scratchpad\ecfix\tools"
O = r"C:\Users\<user>\Desktop\e60-launcher-repo\e60-launcher\oldApks"
def pack(src, built, changed, out):
    helper = open('helper/classes.dex', 'rb').read()
    bz = zipfile.ZipFile(built)
    with zipfile.ZipFile(src) as zs, zipfile.ZipFile(out + '.raw', 'w') as zo:
        names = zs.namelist()
        dexes = sorted(int(m.group(1) or 1) for n in names for m in [re.fullmatch(r'classes(\d*)\.dex', n)] if m)
        nxt = 'classes%d.dex' % (max(dexes) + 1)
        for i in zs.infolist():
            zi = zipfile.ZipInfo(i.filename, date_time=i.date_time)
            zi.compress_type, zi.external_attr = i.compress_type, i.external_attr
            data = bz.read(i.filename) if i.filename in changed else zs.read(i.filename)
            zo.writestr(zi, data)
        zi = zipfile.ZipInfo(nxt, date_time=(2009, 1, 1, 0, 0, 0)); zi.compress_type = zipfile.ZIP_DEFLATED
        zo.writestr(zi, helper)
    print(os.path.basename(out), ': podmienione', changed, '+ pomocnik jako', nxt)
    subprocess.run([os.path.join(BT, 'zipalign.exe'), '-p', '-f', '4', out + '.raw', out + '.aligned'], check=True)
    subprocess.run([os.path.join(BT, 'apksigner.bat'), 'sign', '--key', os.path.join(K, 'platform.pk8'), '--cert',
                    os.path.join(K, 'platform.x509.pem'), '--out', out, out + '.aligned'], check=True, shell=True)
    os.remove(out + '.raw'); os.remove(out + '.aligned')
pack(os.path.join(O, 'BTSuite.apk'), 'bt_built.apk', ['classes19.dex'], 'BTSuite-E60.apk')
pack(os.path.join(O, 'EventCenter.apk'), 'ec_built.apk', ['classes.dex'], 'EventCenter-E60-v3.apk')
