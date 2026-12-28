package com.fanmade.tkfmdefense;

import java.nio.charset.StandardCharsets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 계정 서버 요청 서명 계산 (안드로이드에 의존하지 않음: 서버 TkfmClientGuard와 같은 규칙) */
final class AppSign {
    private AppSign() { }

    /** HMAC-SHA256(key, "tkfm1\n" 앱버전 \n build \n 시각 \n METHOD \n 경로 \n sha256(본문) \n sha256(index.html)) */
    static byte[] mac(byte[] key, int code, long build, long t, String method, String path, String bodySha256, String indexSha256) throws Exception {
        String msg = "tkfm1\n" + code + "\n" + build + "\n" + t + "\n" + method + "\n" + path + "\n" + bodySha256 + "\n" + indexSha256;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
    }
}
