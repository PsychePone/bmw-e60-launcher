"""EventCenter-E60 v2 (21.11.2026): poprawka łatki v1 edycją bajtów classes.dex z EventCenter-E60.apk (v1).
v1 wołała KeyEvent.changeMetaState – na Androidzie radia nie istnieje (NoSuchMethodError przy każdym obrocie gałki).
v2: obrót w lewo = KEYCODE_NAVIGATE_PREVIOUS (260), wywołania changeMetaState + move-result zamienione na nop.
Przesunięcia dotyczą dokładnie classes.dex z v1 (sprawdzane asercjami). Potem pack_v2.py (zip, zipalign, podpis kluczem
platformy AOSP). Wynik: SHA-256 320d8509…, sprawdzone w aucie 21.11.2026.
"""
import hashlib, zlib, sys
d = bytearray(open('classes.dex','rb').read())
def put(off, old, new):
    assert d[off:off+len(old)//2] == bytes.fromhex(old), (hex(off), d[off:off+len(old)//2].hex())
    d[off:off+len(new)//2] = bytes.fromhex(new)
# obrót w lewo: pseudo-kod 0x1003d -> KEYCODE_NAVIGATE_PREVIOUS (260 = 0x104) zamiast TAB (0x3d)
put(0x724f80, '13043d00', '13040401')
# usunięcie KeyEvent.changeMetaState (nie istnieje na Androidzie radia) + move-result-object -> nop x4
put(0x724f94, '712078102000' + '0c00', '0000' * 4)
put(0x724fb8, '712078102000' + '0c00', '0000' * 4)
d[12:32] = hashlib.sha1(d[32:]).digest()
d[8:12] = (zlib.adler32(bytes(d[12:])) & 0xffffffff).to_bytes(4, 'little')
open('classes.patched.dex','wb').write(d); print('ok', len(d))
