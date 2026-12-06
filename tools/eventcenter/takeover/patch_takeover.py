import io, os
def patch(p, pairs):
    s = io.open(p, encoding='utf-8').read()
    for a, b, n in pairs:
        assert s.count(a) == n, (p, a[:70], s.count(a))
        s = s.replace(a, b)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(s)

# BTSuite: okno rozmowy KSW przez pomocnika (3 miejsca)
CALL = 'Lcom/szchoiceway/uicontroller/BTFloatWndBase;->showBTFloatWnd()V'
NEW = 'Lpl/grabiec/e60/Takeover;->showBtFloat(Ljava/lang/Object;)V'
d = 'bt/smali_classes19/com/szchoiceway/btsuite/'
patch(d + 'BTService$2.smali', [('invoke-virtual {v2}, ' + CALL, 'invoke-static {v2}, ' + NEW, 1)])
patch(d + 'BTService$BTSrvModule.smali', [('invoke-virtual {v4}, ' + CALL, 'invoke-static {v4}, ' + NEW, 2)])

# EventCenter: ekran cofania i otwarcie kamery tylko bez launchera E60
GUARD = '''    # E60: kamere cofania przejmuje launcher E60 (pl.grabiec.e60.Takeover, classes2.dex)
    invoke-static {}, Lpl/grabiec/e60/Takeover;->camera()Z

    move-result v0

    if-eqz v0, :e60_factory

    return-void

    :e60_factory
'''
p = 'ec/smali/com/szchoiceway/eventcenter/mipi/MipiViewReverse.smali'
patch(p, [
    ('.method public showView()V\n    .locals 3\n\n', '.method public showView()V\n    .locals 3\n\n' + GUARD + '\n', 1),
    ('.method public openCamera(I)V\n    .locals 3\n\n', '.method public openCamera(I)V\n    .locals 3\n\n' + GUARD + '\n', 1),
])
print('ok')

# EventCenter: gałka – obrót w lewo = KEYCODE_NAVIGATE_PREVIOUS (0x104) zamiast DPAD_UP (0x13, ten sam co wychylenie w górę)
patch('ec/smali/com/szchoiceway/eventcenter/EventService$2$1.smali', [(
    '    :pswitch_0\n    const/16 v2, 0x5dd\n\n    move v6, v4\n\n    goto :goto_0\n',
    '    :pswitch_0\n    const/16 v2, 0x5dd\n\n    move v6, v4\n\n    # E60: obrot w lewo = NAVIGATE_PREVIOUS\n    const/16 v14, 0x104\n\n    goto :goto_1\n', 1)])
print('galka ok')

# EventCenter v4 (24.11.2026): słuchawka na kierownicy poza rozmową – bez fabrycznej aplikacji BT, gdy działa launcher
# (onCmdKSW0x00_0xA1_0x17Event, przycisk 17 → postRunModeActivity(SRC_BT) → BTMainActivity)
patch('ec/smali/com/szchoiceway/eventcenter/EventService$2$1.smali', [(
    '    .line 2693\n    :cond_37\n',
    '    .line 2693\n    :cond_37\n    # E60: aplikacje BT KSW pomija launcher E60 (Takeover.phoneKey)\n'
    '    invoke-static {}, Lpl/grabiec/e60/Takeover;->phoneKey()Z\n\n    move-result v1\n\n    if-nez v1, :goto_19\n\n', 1)])
print('sluchawka ok')

# EventCenter v4: gałka – launcher na wierzchu obsługuje ją z K-CAN, EventCenter nie wstrzykuje klawiszy (Takeover.knob,
# flaga e60_takeover_knob z launchera). Radio 24.11.2026: TAB trafiał do Map i fokus skakał o kilka pozycji.
patch('ec/smali/com/szchoiceway/eventcenter/EventService$2$1.smali', [(
    '    .line 2517\n    :goto_1\n',
    '    .line 2517\n    :goto_1\n    # E60: launcher na wierzchu obsluguje galke z K-CAN (Takeover.knob) - bez klawiszy\n'
    '    invoke-static {}, Lpl/grabiec/e60/Takeover;->knob()Z\n\n    move-result v10\n\n    if-eqz v10, :e60_knob_keys\n\n'
    '    return-void\n\n    :e60_knob_keys\n', 1)])
print('galka-przejecie ok')
