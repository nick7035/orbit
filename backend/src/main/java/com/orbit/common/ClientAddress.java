package com.orbit.common;

import java.net.InetAddress;
import java.util.regex.Pattern;

/** 주소(IP)별로 횟수를 셀 때 쓰는 키 (커뮤니티 · 팀 가입 QR) */
public final class ClientAddress {

    private static final Pattern IP_CHARS = Pattern.compile("[0-9A-Fa-f:.]+");

    private ClientAddress() {
    }

    /** IPv6 는 앞 64비트로 묶어요 (주소를 바꿔 가며 피하지 못하게). 형식을 못 읽으면 그대로 */
    public static String key(String address) {
        if (address == null) {
            return "";
        }
        if (address.indexOf(':') < 0) {
            return address;
        }
        // IP 글자가 아닌 값은 getByName 이 DNS 조회를 할 수 있어서 부르지 않아요
        if (!IP_CHARS.matcher(address).matches()) {
            return address;
        }
        try {
            String bare = address.indexOf('%') >= 0 ? address.substring(0, address.indexOf('%')) : address;
            byte[] b = InetAddress.getByName(bare).getAddress();
            if (b.length != 16) {
                return address;
            }
            StringBuilder sb = new StringBuilder("v6:");
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", b[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return address;
        }
    }
}
