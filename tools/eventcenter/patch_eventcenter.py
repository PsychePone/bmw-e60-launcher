"""Poprawka gałki w fabrycznym EventCenter KSW (Piotr, 20.11.2026: „gałka w lewo to obrót w lewo”).

Co zmienia (tylko classes.dex, reszta APK bajt w bajt jak w oryginale):
  1. EventService$2$1.onCmdKSW0x00_0xA1_0x17Event, :pswitch_0 (obrót w lewo, kod KSW 1501):
     klawisz do aplikacji z fokusem = pseudo-kod 0x1003d zamiast DPAD_UP (0x13), który wysyłało też wychylenie w górę.
  2. EventService.lambda$sendKeyDownUpSync$6: pseudo-kod 0x1003d → KEYCODE_TAB z META_SHIFT_ON | META_SHIFT_LEFT_ON
     (KeyEvent.changeMetaState), czyli Shift+TAB = „poprzedni”. Obrót w prawo dalej TAB.

Użycie (Windows, JDK 21, Android SDK build-tools 36):
  python patch_eventcenter.py EventCenter.apk EventCenter-E60.apk
Wymaga w tym samym folderze: apktool.jar (github.com/iBotPeaches/Apktool, 2.10.0) oraz publicznego klucza testowego
platformy AOSP platform.pk8 / platform.x509.pem (android.googlesource.com/platform/build, target/product/security) –
tym kluczem jest podpisany oryginalny EventCenter (certyfikat SHA-256 c8a2e9bc…).

Dlaczego dex podmieniany w oryginalnym ZIP-ie: apktool na Windows gubi zasoby res/ o nazwach różniących się tylko
wielkością liter (NTFS), więc pełne przebudowanie APK traci ~1000 plików.
"""
import os
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
BT = os.path.join(os.environ.get("ANDROID_HOME", r"C:\Users\<user>\AppData\Local\Android\Sdk"), "build-tools", "36.0.0")


def run(*a):
    print(">", " ".join(a))
    subprocess.run(a, check=True, shell=a[0].endswith(".bat"))


def patch_smali(root):
    d = os.path.join(root, "smali", "com", "szchoiceway", "eventcenter")
    p = os.path.join(d, "EventService$2$1.smali")
    s = open(p, encoding="utf-8").read()
    a = "    :pswitch_0\n    const/16 v2, 0x5dd\n\n    move v6, v4\n\n    goto :goto_0\n"
    b = ("    :pswitch_0\n    const/16 v2, 0x5dd\n\n    move v6, v4\n\n"
         "    # E60: obrot w lewo = Shift+TAB (bylo DPAD_UP jak wychylenie w gore)\n"
         "    const v14, 0x1003d\n\n    goto :goto_1\n")
    assert s.count(a) == 1, "nie znaleziono :pswitch_0 obrotu w lewo"
    open(p, "w", encoding="utf-8").write(s.replace(a, b))

    p = os.path.join(d, "EventService.smali")
    s = open(p, encoding="utf-8").read()
    head = ".method synthetic lambda$sendKeyDownUpSync$6$com-szchoiceway-eventcenter-EventService(I)V"
    i = s.index(head)
    j = s.index(".end method", i) + len(".end method")
    body = head + """
    .locals 3

    const/4 v2, 0x0

    const v0, 0x1003d

    if-ne p1, v0, :e60_plain

    const/16 p1, 0x3d

    const/16 v2, 0x41

    :e60_plain
    new-instance v0, Landroid/view/KeyEvent;

    const/4 v1, 0x0

    invoke-direct {v0, v1, p1}, Landroid/view/KeyEvent;-><init>(II)V

    invoke-static {v0, v2}, Landroid/view/KeyEvent;->changeMetaState(Landroid/view/KeyEvent;I)Landroid/view/KeyEvent;

    move-result-object v0

    invoke-virtual {p0, v0}, Lcom/szchoiceway/eventcenter/EventService;->sendKeySync(Landroid/view/KeyEvent;)V

    const-wide/16 v0, 0xa

    invoke-static {v0, v1}, Landroid/os/SystemClock;->sleep(J)V

    new-instance v0, Landroid/view/KeyEvent;

    const/4 v1, 0x1

    invoke-direct {v0, v1, p1}, Landroid/view/KeyEvent;-><init>(II)V

    invoke-static {v0, v2}, Landroid/view/KeyEvent;->changeMetaState(Landroid/view/KeyEvent;I)Landroid/view/KeyEvent;

    move-result-object v0

    invoke-virtual {p0, v0}, Lcom/szchoiceway/eventcenter/EventService;->sendKeySync(Landroid/view/KeyEvent;)V

    return-void
.end method"""
    open(p, "w", encoding="utf-8").write(s[:i] + body + s[j:])


def main(src, out):
    work = os.path.join(os.path.dirname(os.path.abspath(out)), "ec_work")
    run("java", "-jar", os.path.join(HERE, "apktool.jar"), "d", "-r", "-f", "-o", work, src)
    patch_smali(work)
    built = work + ".apk"
    run("java", "-jar", os.path.join(HERE, "apktool.jar"), "b", "-o", built, work)
    raw = work + ".raw.apk"
    dex = zipfile.ZipFile(built).read("classes.dex")
    with zipfile.ZipFile(src) as zs, zipfile.ZipFile(raw, "w") as zo:
        for i in zs.infolist():
            zi = zipfile.ZipInfo(i.filename, date_time=i.date_time)
            zi.compress_type, zi.external_attr = i.compress_type, i.external_attr
            zo.writestr(zi, dex if i.filename == "classes.dex" else zs.read(i.filename))
    aligned = work + ".aligned.apk"
    run(os.path.join(BT, "zipalign.exe"), "-p", "-f", "4", raw, aligned)
    run(os.path.join(BT, "apksigner.bat"), "sign", "--key", os.path.join(HERE, "platform.pk8"),
        "--cert", os.path.join(HERE, "platform.x509.pem"), "--out", out, aligned)
    run(os.path.join(BT, "apksigner.bat"), "verify", "--print-certs", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
