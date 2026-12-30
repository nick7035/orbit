package kr.co.orbitstation.app;

import android.app.Notification;

import com.google.androidbrowserhelper.trusted.DelegationService;

/** 크롬이 알림에 붙이는 사이트 주소(orbitstation.co.kr)를 빼고 띄워요. 앱 이름과 그림으로 이미 알 수 있어요 */
public class OrbitDelegationService extends DelegationService {
    @Override
    public boolean onNotifyNotificationWithChannel(String tag, int id, Notification notification, String channelName) {
        hideOrigin(notification);
        hideOrigin(notification.publicVersion); // 잠금 화면에서 내용을 숨겼을 때 대신 보이는 알림
        return super.onNotifyNotificationWithChannel(tag, id, notification, channelName);
    }

    private static void hideOrigin(Notification notification) {
        if (notification != null) notification.extras.remove(Notification.EXTRA_SUB_TEXT);
    }
}
