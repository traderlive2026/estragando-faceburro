#!/bin/bash
# Monta o instalador assinado. Uso: ./montar.sh
set -e
cd "$(dirname "$0")"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export EF_KEYSTORE="$PWD/../chaves/estragando.p12" EF_SENHA="$(cat ../chaves/senha.txt)"
./gradlew --offline -q :app:assembleRelease "$@"
V=$(grep '^versao=' gradle.properties | cut -d= -f2)
cp app/build/outputs/apk/release/app-release.apk "../Estragando-Faceburro-$V.apk"
ls -la "../Estragando-Faceburro-$V.apk"
