package com.orbit.chat.link;

import java.net.Inet4Address;
import java.net.InetAddress;

/** 누구나 접속할 수 있는 인터넷 주소인지. 우리 서버 안쪽·내부망·클라우드 설정 주소(169.254.169.254)는 아니에요 */
final class PublicAddress {

    private PublicAddress() {
    }

    static boolean is(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        int a0 = b[0] & 0xff;
        int a1 = b[1] & 0xff;
        int a2 = b[2] & 0xff;
        if (address instanceof Inet4Address) {
            return a0 != 0 && a0 < 240
                    && !(a0 == 100 && a1 >= 64 && a1 < 128)      // 통신사 내부망
                    && !(a0 == 192 && a1 == 0 && (a2 == 0 || a2 == 2))
                    && !(a0 == 192 && a1 == 88 && a2 == 99)
                    && !(a0 == 198 && (a1 == 18 || a1 == 19))
                    && !(a0 == 198 && a1 == 51 && a2 == 100)
                    && !(a0 == 203 && a1 == 0 && a2 == 113);
        }
        // IPv6 는 공인 대역(2000::/3)만. 안에 IPv4 를 담을 수 있는 대역(6to4·Teredo)과 특수 대역은 빼요
        return (a0 & 0xe0) == 0x20
                && !(a0 == 0x20 && a1 == 0x02)
                && !(a0 == 0x20 && a1 == 0x01 && (a2 < 0x02 || (a2 == 0x0d && (b[3] & 0xff) == 0xb8)));
    }
}
