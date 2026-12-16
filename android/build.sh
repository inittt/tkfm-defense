#!/bin/sh
# 텐카푸마 디펜스 APK 빌드
# 필요: JDK, Android build-tools 35, platform android-35
#   BT=build-tools 경로  AJ=android.jar 경로
#   KS=서명 키(keystore) 경로  KS_PASS=키 비밀번호
# 서명 키는 저장소에 올리지 않습니다. 업데이트가 덮어 설치되려면 항상 같은 키로 서명해야 합니다.
set -e
cd "$(dirname "$0")"
BT=${BT:?build-tools 경로}; AJ=${AJ:?android.jar 경로}; KS=${KS:?keystore 경로}; KS_PASS=${KS_PASS:?keystore 비밀번호}
python3 ../tools/build_content.py   # 웹 버전(web/index.html)을 코드·그림 파일로 나눔 → dist/content
rm -rf assets && mkdir -p assets && cp -r ../dist/content/. assets/   # 앱 기본 내용
rm -rf build; mkdir -p build/res build/classes build/dex
$BT/aapt2 compile --dir res -o build/res/
$BT/aapt2 link -o build/unsigned.apk -I $AJ --manifest AndroidManifest.xml -A assets build/res/*.flat --auto-add-overlay
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d build/classes src/com/fanmade/tkfmdefense/*.java
$BT/d8 --release --min-api 24 --lib $AJ --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../unsigned.apk classes.dex)
$BT/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --ks "$KS" --ks-pass "pass:$KS_PASS" --out build/TenkafumaDefense.apk build/aligned.apk
echo "완료: android/build/TenkafumaDefense.apk"
