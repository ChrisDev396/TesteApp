P=com.games.testeapp; mkdir -p saida; F=0
tap(){ # atributo valor
 for i in 1 2 3 4 5; do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml u.xml >/dev/null 2>&1
 c=$(python3 - "$1" "$2" <<'P'
import sys,re,xml.etree.ElementTree as E
for n in E.parse('u.xml').iter('node'):
    if n.get(sys.argv[1],'').lower()==sys.argv[2].lower():
        a=list(map(int,re.findall(r'\d+',n.get('bounds')))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
P
); [ -n "$c" ] && { adb shell input tap $c; echo "tap $2 $c"; C="$c"; return; }; sleep 1; done; echo "NAO ACHOU $2"; F=1; }
shot(){ adb exec-out screencap -p > saida/$1.png; }
fg(){ adb shell dumpsys activity services $P | grep -c 'isForeground=true'; }
quer(){ [ "$2" = "$3" ] && echo "OK $1" || { echo "FALHA $1: $2 != $3"; F=1; }; }
abrir(){ adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 4; }
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
adb root; sleep 3; adb wait-for-device; adb shell setprop log.tag.x x
abrir; shot 1-pronto
botao(){ adb shell input tap $C; }
echo "== 1: grava, HOME, tela apagada, volta, para"
tap content-desc Gravar; sleep 4; shot 2-gravando
adb shell input keyevent HOME; sleep 5; quer "servico ativo fora do app" "$(fg)" 1; shot 3-home
adb shell input keyevent 223; sleep 5; quer "ativo tela apagada" "$(fg)" 1
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1
abrir; shot 4-voltou; botao; sleep 3; quer "parou" "$(fg)" 0; shot 5-parado
echo "== 2: para pela notificacao"
tap content-desc Gravar; sleep 3; adb shell input keyevent HOME; sleep 3
adb shell cmd statusbar expand-notifications; sleep 3; shot 6-notificacao; adb shell dumpsys notification --noredact | grep -m1 -o "\"Parar\".*"; adb shell am startservice -n $P/.GravacaoService -a $P.PARAR; sleep 3
quer "parou pela notificacao" "$(fg)" 0; shot 7-aviso; adb shell cmd statusbar collapse
echo "== 3: tira dos recentes"
abrir; tap content-desc "Trocar câmera"; sleep 3; shot 8-frontal; tap content-desc Gravar; sleep 3; adb shell input keyevent HOME; sleep 1
T=$(adb shell dumpsys activity activities | grep -oE "(TaskRecord|Task)\{[^}]*$P[^}]*\}" | grep -oE '#[0-9]+' | head -1 | tr -d '#')
S=$(adb shell am stack list | grep -B8 "$P/" | grep -oE '(Stack|RootTask) id=[0-9]+' | tail -1 | grep -oE '[0-9]+'); echo "task $T stack $S"
adb shell am stack remove ${S:-$T}; sleep 5; quer "ativo sem a tarefa" "$(fg)" 1
abrir; botao; sleep 3; quer "parou" "$(fg)" 0
echo "== arquivos"
adb shell ls -l /sdcard/Movies/TesteApp; adb pull /sdcard/Movies/TesteApp saida/ >/dev/null
n=0; for v in saida/TesteApp/*.mp4; do n=$((n+1)); echo "$v"; ffprobe -v error -show_entries stream=codec_name,width,height,duration,nb_frames:stream_side_data=rotation:format=duration -of compact "$v" || F=1
 echo "maior intervalo entre quadros: $(ffprobe -v error -select_streams v -show_entries packet=pts_time -of csv=p=0 "$v" | tr -d , | sort -n | awk 'NR>1&&$1-p>m{m=$1-p}{p=$1}END{print m}')"; done
quer "3 videos" $n 3
adb logcat -d > saida/log.txt; grep -E ' [EW] Gravacao|FATAL|ANR in|Camera3|CameraService|EmulatedFake|MPEG4Writer.*(E|W)' saida/log.txt | grep -v '	at ' | cut -c1-230 | tail -90
grep -q "FATAL EXCEPTION" saida/log.txt && F=1
A=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
for f in saida/*.png; do ffmpeg -v error -y -i $f -vf scale=400:-1 prints-$A-$(basename $f); done
ffmpeg -v error -y -ss 2 -i "$(ls saida/TesteApp/*.mp4 | head -1)" -frames:v 1 -vf scale=300:-1 prints-$A-video.png
git config user.name teste; git config user.email teste@example.invalid; git checkout -q -b prints; git add prints-*; git commit -qm prints; git push -qf origin prints:refs/heads/claude/prints-$A
exit $F
