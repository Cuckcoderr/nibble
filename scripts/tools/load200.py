"""Put the 200 invented books on the EMULATOR. Needs the debug build installed. usage: load200.py"""
import sys; sys.path.insert(0,'scripts/out/identity-build')
from cap import *
assert S.startswith('emulator-')
D='scripts/out/identity-build/'
print(adb('install','-r','-d','android/app/build/outputs/apk/debug/app-debug.apk')[-60:])
sh(f'am force-stop {P}')
adb('push',D+'data200.tar','/data/local/tmp/d.tar')
sh(f"run-as {P} sh -c 'rm -rf databases files/library shared_prefs'")
sh(f'cat /data/local/tmp/d.tar | run-as {P} tar xf -'); sh('rm /data/local/tmp/d.tar')
style(theme='paper',dark=False,font_size=21,reading_style_update_1_done=True)
print('books',sh(f"run-as {P} sh -c 'ls files/library/books | wc -l'"))
