package com.orbit.common.realtime;

import java.util.Map;

/** 서버끼리만 주고받는 알림이 이 서버에 도착했어요 (화면으로는 안 가요). {@link RealtimeRelay#toServers} 로 보내요 */
public record ServerNotice(String type, Map<String, Object> data) {
}
