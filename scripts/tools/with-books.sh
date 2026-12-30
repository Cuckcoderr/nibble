#!/bin/bash
# in a cloud turn: puts the Books app and its 200 invented books on the phone, as an emulator turn has them, then runs the command
export MSYS_NO_PATHCONV=1; cd "$(git rev-parse --show-toplevel)"; A="adb -s $ANDROID_SERIAL"; P=dev.readonmob.reader; D=$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")/scripts/out/identity-build/books-state; s=$SECONDS
$A install -r "$(cygpath -m $D/books-app.apk)" | tail -1; $A push "$(cygpath -m $D/books.tgz)" /data/local/tmp/books.tgz | tail -1
$A shell "chmod 644 /data/local/tmp/books.tgz; run-as $P sh -c 'gzip -dc < /data/local/tmp/books.tgz | tar xf -'; run-as $P du -sh databases files; settings put system accelerometer_rotation 0; settings put system user_rotation 0"
# This small Android draws nothing by default. Apps started after this line are drawn, so pictures are not black.
echo "drawing was: $($A shell getprop debug.hwui.drawing_enabled)"; $A shell "setprop debug.hwui.drawing_enabled 1; am force-stop $P; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard"; echo "drawing is: $($A shell getprop debug.hwui.drawing_enabled)"
echo "books ready after $((SECONDS-s)) s"; unset MSYS_NO_PATHCONV; "$@"
