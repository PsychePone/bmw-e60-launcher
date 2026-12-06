import zipfile, subprocess, os
src = r"C:\Users\<user>\Desktop\e60-launcher-repo\e60-launcher\oldApks\EventCenter.apk"
dex = open('classes.patched.dex','rb').read()
with zipfile.ZipFile(src) as zs, zipfile.ZipFile('raw.apk','w') as zo:
    for i in zs.infolist():
        zi = zipfile.ZipInfo(i.filename, date_time=i.date_time)
        zi.compress_type, zi.external_attr = i.compress_type, i.external_attr
        zo.writestr(zi, dex if i.filename == 'classes.dex' else zs.read(i.filename))
BT = r"C:\Users\<user>\AppData\Local\Android\Sdk\build-tools\36.0.0"
K = r"C:\Users\<user>\AppData\Local\Temp\claude\c09e8d0364487fe6\b75255f0-e9bd-41e2-a6b2-0df953659980\scratchpad\ecfix\tools"
subprocess.run([os.path.join(BT,'zipalign.exe'),'-p','-f','4','raw.apk','aligned.apk'], check=True)
subprocess.run([os.path.join(BT,'apksigner.bat'),'sign','--key',os.path.join(K,'platform.pk8'),'--cert',os.path.join(K,'platform.x509.pem'),'--out','EventCenter-E60.apk','aligned.apk'], check=True, shell=True)
subprocess.run([os.path.join(BT,'apksigner.bat'),'verify','--print-certs','EventCenter-E60.apk'], check=True, shell=True)
