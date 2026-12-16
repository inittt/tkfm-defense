# 텐카푸마 Defense (TKFM Defense)

텐카푸마 캐릭터로 즐기는 **비공식 팬메이드** 랜덤 디펜스 게임입니다.
*Unofficial fan-made random defense game featuring TenkafuMA characters.*

## 다운로드

- **안드로이드:** [Releases](../../releases/latest)에서 `TenkafumaDefense.apk`를 받아 설치하세요.
  - 플레이스토어 앱이 아니라서 설치할 때 "출처를 알 수 없는 앱" 허용이 필요할 수 있습니다.
- **웹 버전:** https://inittt.github.io/tkfm-defense/ 에서 바로 플레이할 수 있습니다. (저장 데이터는 브라우저에 따로 저장되며 앱과 이어지지 않습니다)

## 언어

한국어 · English · 简体中文 · 繁體中文 · 日本語 (메인 화면 설정에서 변경)

## 구성

| 폴더 | 내용 |
|---|---|
| `web/index.html` | 게임 전체 (HTML 파일 하나) |
| `android/` | 웹 버전을 감싸는 안드로이드 앱 (`build.sh`로 빌드, 업데이트 기능 포함) |
| `tools/build_content.py` | 게임을 코드·그림 파일로 나누고 `update/`에 반영 |
| `update/` | 업데이트 서버가 읽는 버전 정보와 파일 |

## 업데이트 (v1.1.0부터)

앱은 켤 때 업데이트 서버에서 새 버전을 확인하고, **바뀐 파일만** 받아 둡니다. 메인 화면의 "새 버전 적용하기"를 누르면 바로 적용됩니다.
서버에 연결이 안 되면 마지막으로 받아 둔 버전으로 그대로 실행됩니다.

### 새 버전 내는 법
1. `web/index.html`을 수정하고 `GAME_VERSION`(표시용)과 `GAME_BUILD`(1씩 증가)를 올립니다.
2. `python3 tools/build_content.py --publish` → `update/` 폴더가 새 버전으로 바뀝니다.
3. 커밋·푸시하면 최대 60초 안에 앱 사용자에게 안내됩니다.

앱 자체(`android/`)를 바꿨을 때만 `android/AndroidManifest.xml`의 `versionCode`를 올려 apk를 새로 빌드하고 Release에 올립니다.
`tools/build_content.py`가 그 versionCode를 `update/manifest.json`의 `apk.code`에 넣으므로, 이전 앱에는 "새 앱 버전 받기"가 뜹니다.

## 안내

- 이 게임은 원작 「텐카푸마(天下布魔)」의 비공식 2차 창작물이며, 원작사와 관련이 없습니다.
- 캐릭터와 이름 등 원작의 권리는 원저작권자에게 있습니다.
