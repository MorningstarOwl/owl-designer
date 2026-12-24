#!/bin/bash
# follow-up.sh [N]: does she hear the answer to her own question? N visits on the phone in $ANDROID_SERIAL: "Send a text to myself",
# then the words, as recordings she hears in place of the microphone. It ends at the review card; nothing is sent. The phone must be
# unlocked. Needs ask-text.pcm and ask-words.pcm (16 kHz, 16-bit, mono, no header) in the app's files/hear.
A=${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb; N=house.owl.nyx.personal; : "${ANDROID_SERIAL:?}"; good=0
log() { $A logcat -d -v raw -t "$T" -s NyxPersonal:I; }
for i in $(seq "${1:-5}"); do
    T=$($A shell 'date "+%m-%d %H:%M:%S.000"')
    $A shell "am broadcast --user 0 -n $N/.ShellReceiver --es aloud ask-text.pcm,ask-words.pcm" >/dev/null
    for _ in $(seq 16); do sleep 1; log | grep -q '"text card"' && { good=$((good + 1)); break; }; done
    log | grep '"recognizer error"'
    sleep 1; $A shell input keyevent BACK; sleep 1
done
echo "$good of ${1:-5} reached the review card"
