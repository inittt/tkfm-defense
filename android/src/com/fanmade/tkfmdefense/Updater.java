package com.fanmade.tkfmdefense;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 게임 내용 업데이트 (안드로이드 API 없이 순수 자바: PC에서도 테스트 가능).
 *
 * <ul>
 *   <li>apk 안의 기본 내용: assets/index.html, assets/data/..., assets/manifest.json</li>
 *   <li>받은 내용: {root}/b{build}/... (+ manifest.json), 지금 쓰는 폴더 이름은 {root}/current.txt</li>
 * </ul>
 * 서버 manifest의 build가 더 크면, 바뀐 파일만 받고(같은 sha256 파일은 기존 것을 복사) 전부 검증한 뒤 새 폴더로 바꾼다.
 * 중간에 실패하면 아무것도 바꾸지 않는다. 다음 실행(또는 restart) 때 새 내용이 열린다.
 */
public class Updater {

    /** apk 안의 파일 읽기 (안드로이드에선 AssetManager, 테스트에선 폴더) */
    public interface Assets {
        InputStream open(String path) throws IOException;
    }

    public static final String BUNDLED_URL = "file:///android_asset/index.html";
    private static final Pattern SAFE_PATH = Pattern.compile("^[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*$");
    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");

    private final File root;
    private final Assets assets;
    private final String server; // 예: https://.../tkfm/update
    public int downloads;        // 테스트·로그용: 이번에 받은 파일 수

    public Updater(File root, Assets assets, String server) {
        this.root = root;
        this.assets = assets;
        this.server = server.endsWith("/") ? server.substring(0, server.length() - 1) : server;
    }

    // ---------------- 지금 열 내용 ----------------

    /** 받은 내용이 apk 기본 내용보다 새것이면 그 폴더의 index.html, 아니면 apk 안의 것 */
    public String entryUrl() {
        File dir = activeDir();
        return dir == null ? BUNDLED_URL : "file://" + new File(dir, "index.html").getAbsolutePath();
    }

    /** 지금 쓰는 build (받은 것 또는 apk 기본) */
    public long activeBuild() {
        File dir = activeDir();
        if (dir != null) {
            JSONObject m = readManifest(dir);
            if (m != null) return m.optLong("build", -1);
        }
        JSONObject b = bundledManifest();
        return b == null ? -1 : b.optLong("build", -1);
    }

    /** 지금 여는 index.html 파일 내용 (서버 요청 서명에 해시를 넣어, 고친 게임 코드를 알아보게 함) */
    public byte[] activeIndexBytes() {
        File dir = activeDir();
        if (dir != null) return readFileOrNull(new File(dir, "index.html"));
        try (InputStream in = assets.open("index.html")) { return readAll(in); } catch (IOException e) { return null; }
    }

    /** 받아 둔 폴더 중 apk 기본보다 새것 (없으면 null) */
    File activeDir() {
        String name = readText(new File(root, "current.txt"));
        if (name == null || !name.matches("b\\d+")) return null;
        File dir = new File(root, name);
        JSONObject m = readManifest(dir);
        if (m == null || !new File(dir, "index.html").isFile()) return null;
        JSONObject b = bundledManifest();
        long bundled = b == null ? -1 : b.optLong("build", -1);
        return m.optLong("build", -1) > bundled ? dir : null; // apk를 새로 깔아 기본 내용이 더 새것이면 그걸 씀
    }

    JSONObject bundledManifest() {
        try (InputStream in = assets.open("manifest.json")) {
            return new JSONObject(new String(readAll(in), "UTF-8"));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    static JSONObject readManifest(File dir) {
        String t = readText(new File(dir, "manifest.json"));
        if (t == null) return null;
        try {
            return new JSONObject(t);
        } catch (JSONException e) {
            return null;
        }
    }

    // ---------------- 서버 확인 ----------------

    /** 확인 결과 */
    public static class Result {
        /** 새 앱(apk)이 있으면 그 정보 (code, name, url, urlCn) */
        public JSONObject apk;
        /** 새 내용을 받아 적용 준비를 마쳤으면 그 버전 이름 */
        public String contentVersion;
        public long contentBuild = -1;
        public String error;
    }

    /**
     * 서버에서 manifest를 받아 새 앱·새 내용을 확인하고, 새 내용이 있으면 받아 둔다. 네트워크 스레드에서 호출.
     *
     * @param appCode 지금 앱의 versionCode
     */
    public Result check(int appCode) {
        Result r = new Result();
        downloads = 0;
        try {
            JSONObject m = new JSONObject(new String(get(server + "/manifest"), "UTF-8"));
            JSONObject apk = m.optJSONObject("apk");
            if (apk != null && apk.optInt("code", 0) > appCode && apk.optString("url", "").startsWith("https://")) r.apk = apk;
            long build = m.getLong("build");
            if (build > activeBuild() && m.optInt("minApk", 0) <= appCode) {
                prepare(m);
                r.contentBuild = build;
                r.contentVersion = m.optString("version", String.valueOf(build));
            }
        } catch (Exception e) {
            r.error = e.getClass().getSimpleName() + ": " + e.getMessage(); // 서버에 못 붙으면 그냥 지금 내용으로 계속
        }
        return r;
    }

    /** manifest의 파일을 전부 갖춘 새 폴더를 만들고 current.txt를 바꾼다. 하나라도 실패하면 예외 (바뀌는 것 없음) */
    void prepare(JSONObject m) throws IOException, JSONException {
        long build = m.getLong("build");
        JSONObject files = m.getJSONObject("files");
        if (!files.has("index.html")) throw new IOException("manifest에 index.html이 없습니다");
        root.mkdirs();
        File tmp = new File(root, "b" + build + ".part");
        deleteTree(tmp);
        if (!tmp.mkdirs()) throw new IOException("폴더를 만들 수 없습니다: " + tmp);

        // 이미 가진 파일 (sha256 → 어디서 복사할지): apk 기본 내용 + 지금 받은 내용
        final Map<String, String> fromAssets = new HashMap<>();
        final Map<String, File> fromDir = new HashMap<>();
        JSONObject bm = bundledManifest();
        if (bm != null) for (String[] e : entries(bm)) fromAssets.put(e[1], e[0]);
        final File cur = activeDir();
        if (cur != null) {
            JSONObject cm = readManifest(cur);
            if (cm != null) for (String[] e : entries(cm)) fromDir.put(e[1], new File(cur, e[0]));
        }

        try {
            for (Iterator<String> it = files.keys(); it.hasNext(); ) {
                String path = it.next();
                String sha = files.getJSONObject(path).getString("sha256");
                if (!SAFE_PATH.matcher(path).matches() || path.contains("..")) throw new IOException("허용되지 않는 경로: " + path);
                if (!SHA256.matcher(sha).matches()) throw new IOException("sha256 형식 오류: " + path);
                File dst = new File(tmp, path);
                dst.getParentFile().mkdirs();
                byte[] data = null;
                if (fromDir.containsKey(sha)) data = readFileOrNull(fromDir.get(sha));
                if (data == null && fromAssets.containsKey(sha)) {
                    try (InputStream in = assets.open(fromAssets.get(sha))) { data = readAll(in); } catch (IOException ignored) { data = null; }
                }
                if (data == null || !sha.equals(sha256(data))) { // 없거나 손상 → 서버에서 받기
                    data = get(server + "/files/" + path + "?h=" + sha);
                    downloads++;
                    if (!sha.equals(sha256(data))) throw new IOException("받은 파일이 손상됨: " + path);
                }
                try (OutputStream out = new FileOutputStream(dst)) { out.write(data); }
            }
            try (OutputStream out = new FileOutputStream(new File(tmp, "manifest.json"))) { out.write(m.toString().getBytes("UTF-8")); }
        } catch (IOException | JSONException e) {
            deleteTree(tmp);
            throw e;
        }

        // 완성된 폴더로 교체 → current.txt 갱신 (원자적으로 이름 바꾸기)
        File fin = new File(root, "b" + build);
        deleteTree(fin);
        if (!tmp.renameTo(fin)) { deleteTree(tmp); throw new IOException("폴더 이름을 바꿀 수 없습니다"); }
        File curTmp = new File(root, "current.txt.tmp");
        try (OutputStream out = new FileOutputStream(curTmp)) { out.write(fin.getName().getBytes("UTF-8")); }
        if (!curTmp.renameTo(new File(root, "current.txt"))) {
            new File(root, "current.txt").delete();
            if (!curTmp.renameTo(new File(root, "current.txt"))) throw new IOException("current.txt를 바꿀 수 없습니다");
        }
        // 오래된 폴더 정리 (새 폴더와, 지금 화면에 열려 있을 수 있는 이전 폴더는 남김)
        File[] all = root.listFiles();
        if (all != null) for (File f : all) {
            if (!f.isDirectory() || f.equals(fin) || f.equals(cur)) continue;
            if (f.getName().matches("b\\d+(\\.part)?")) deleteTree(f);
        }
    }

    /** manifest의 (경로, sha256) 목록 (형식이 맞는 것만) */
    private static java.util.List<String[]> entries(JSONObject manifest) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        JSONObject files = manifest.optJSONObject("files");
        if (files == null) return out;
        for (Iterator<String> it = files.keys(); it.hasNext(); ) {
            String p = it.next();
            JSONObject e = files.optJSONObject(p);
            if (e != null && SHA256.matcher(e.optString("sha256", "")).matches() && SAFE_PATH.matcher(p).matches()) out.add(new String[]{p, e.optString("sha256")});
        }
        return out;
    }

    // ---------------- 도구 ----------------

    static byte[] get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept-Encoding", "gzip"); // 직접 지정 → 압축 해제도 직접 (안드로이드·PC 동일하게)
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code + " " + url);
            InputStream in = c.getInputStream();
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            try (InputStream s = in) { return readAll(s); }
        } finally {
            c.disconnect();
        }
    }

    static String sha256(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    static byte[] readFileOrNull(File f) {
        if (f == null || !f.isFile()) return null;
        try (InputStream in = new FileInputStream(f)) { return readAll(in); } catch (IOException e) { return null; }
    }

    static String readText(File f) {
        byte[] b = readFileOrNull(f);
        if (b == null) return null;
        try { return new String(b, "UTF-8").trim(); } catch (IOException e) { return null; }
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
