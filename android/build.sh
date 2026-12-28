#!/bin/sh
# 텐카푸마 디펜스 APK 빌드
# 필요: JDK, Android build-tools 35, platform android-35
#   BT=build-tools 경로  AJ=android.jar 경로
#   KS=서명 키(keystore) 경로  KS_PASS=키 비밀번호
#   APP_MASTER=계정 서버 요청 서명용 마스터 키 파일 경로 (서버 환경 변수 TKFM_APP_MASTER_KEY와 같은 값)
# 서명 키와 마스터 키는 저장소에 올리지 않습니다. 업데이트가 덮어 설치되려면 항상 같은 키로 서명해야 합니다.
# apk에는 마스터 키가 아니라 이 앱 버전(versionCode) 전용 키만 들어갑니다 → 앱 버전을 올릴 때마다 키가 바뀜
set -e
cd "$(dirname "$0")"
BT=${BT:?build-tools 경로}; AJ=${AJ:?android.jar 경로}; KS=${KS:?keystore 경로}; KS_PASS=${KS_PASS:?keystore 비밀번호}; APP_MASTER=${APP_MASTER:?마스터 키 파일 경로}
python3 ../tools/build_content.py   # 웹 버전(web/index.html)을 코드·그림 파일로 나눔 → dist/content
rm -rf assets && mkdir -p assets && cp -r ../dist/content/. assets/   # 앱 기본 내용
rm -rf build; mkdir -p build/res build/classes build/dex build/gen
python3 - "$APP_MASTER" > build/gen/AppKey.java <<'PY'   # 이 앱 버전 전용 키 = HMAC(마스터 키, "tkfm-apk-" + versionCode), 그대로 보이지 않게 섞어 넣음
import hmac, hashlib, re, secrets, sys
master = open(sys.argv[1], encoding="utf-8").read().strip()
code = int(re.search(r'android:versionCode="(\d+)"', open("AndroidManifest.xml", encoding="utf-8").read()).group(1))
key = hmac.new(master.encode(), f"tkfm-apk-{code}".encode(), hashlib.sha256).digest()
mask = secrets.token_bytes(len(key)); x = bytes(a ^ b for a, b in zip(key, mask))
arr = lambda b: ", ".join(str(v - 256 if v > 127 else v) for v in b)
print("package com.fanmade.tkfmdefense;\n/** 빌드할 때 만들어지는 파일 (저장소에 없음) */\nfinal class AppKey {\n    private static final byte[] A = {" + arr(x) + "};\n    private static final byte[] B = {" + arr(mask) + "};\n    static byte[] get() { byte[] k = new byte[A.length]; for (int i = 0; i < k.length; i++) k[i] = (byte) (A[i] ^ B[i]); return k; }\n}")
PY
$BT/aapt2 compile --dir res -o build/res/
$BT/aapt2 link -o build/unsigned.apk -I $AJ --manifest AndroidManifest.xml -A assets build/res/*.flat --auto-add-overlay
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d build/classes src/com/fanmade/tkfmdefense/*.java build/gen/AppKey.java
$BT/d8 --release --min-api 24 --lib $AJ --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../unsigned.apk classes.dex)
$BT/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --ks "$KS" --ks-pass "pass:$KS_PASS" --out build/TenkafumaDefense.apk build/aligned.apk
echo "완료: android/build/TenkafumaDefense.apk"
