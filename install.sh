#!/usr/bin/env bash
# Compila, instala no celular via USB e religa o que o HyperOS desliga a cada reinstalação.
set -euo pipefail
cd "$(dirname "$0")"
P=dev.caionazario.island
APK=app/build/outputs/apk/release/app-release.apk
./gradlew -q assembleRelease
# Versão antiga com outra assinatura (a de desenvolvimento) não deixa atualizar: remove antes.
if ! adb install -r "$APK"; then
  adb uninstall $P
  adb install "$APK"
fi
# O HyperOS reseta o "Início automático" alguns segundos depois de instalar: espera antes de religar.
sleep 6
adb shell appops set $P 10008 allow                      # "Início automático" (MIUI)
adb shell dumpsys deviceidle whitelist +$P >/dev/null     # bateria sem restrição
# Desliga e religa a acessibilidade: limpa o estado "travado" que o sistema marca quando o
# processo é morto (reinstalação, limpeza de recentes) e que impede o serviço de voltar.
# Mexe só no Island: outros serviços de acessibilidade ativos são preservados.
SVC=$P/$P.IslandService
others=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r' | tr ':' '\n' \
  | grep -v -x -e "$SVC" -e null -e '' | paste -sd: || true)
if [ -n "$others" ]; then
  adb shell settings put secure enabled_accessibility_services "$others"
else
  adb shell settings delete secure enabled_accessibility_services >/dev/null
fi
sleep 1
adb shell settings put secure enabled_accessibility_services "${others:+$others:}$SVC"
adb shell settings put secure accessibility_enabled 1
adb shell cmd notification disallow_listener $P/$P.NotifListener
adb shell cmd notification allow_listener $P/$P.NotifListener
