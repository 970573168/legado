package io.legado.app.study;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import static org.junit.Assert.*;

public class StudyLaunchTest {
    private final Instrumentation driver = InstrumentationRegistry.getInstrumentation();

    private View find(View v, String prefix) {
        if (!v.isShown()) return null;
        if (v instanceof TextView && ((TextView)v).getText().toString().startsWith(prefix)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for (int i=0;i<group.getChildCount();i++) {
                View hit=find(group.getChildAt(i),prefix);
                if (hit!=null) return hit;
            }
        }
        return null;
    }

    private void expect(Activity activity, String prefix, boolean click) {
        long until=SystemClock.uptimeMillis()+15000;
        boolean[] found={false};
        do {
            driver.runOnMainSync(() -> {
                View hit=find(activity.getWindow().getDecorView(),prefix);
                found[0]=hit!=null && (!click || hit.performClick());
            });
            if(found[0])return;
            SystemClock.sleep(150);
        } while(SystemClock.uptimeMillis()<until);
        fail("Missing visible control: "+prefix);
    }

    @Test public void launchReadAndReturn() {
        Intent start=new Intent(driver.getTargetContext(),StudyActivity.class);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity=driver.startActivitySync(start);
        try {
            driver.waitForIdleSync();
            expect(activity,"互动体验",false);
            // Allow the shelf query to release the single-writer lock before pressing the demo.
            SystemClock.sleep(1500);
            expect(activity,"互动体验",true);
            expect(activity,"Rain rattles",false);
            driver.runOnMainSync(() -> assertNull(find(activity.getWindow().getDecorView(),"雨点敲着")));
            expect(activity,"看译文",true);
            expect(activity,"雨点敲着",false);
            expect(activity,"收起译文",true);
            expect(activity,"菜单",true);
            expect(activity,"剧场",true);
            expect(activity,"复制 AI 剧本提示词",false);
        } finally {
            driver.runOnMainSync(activity::finish);
        }
    }
}
