package io.legado.app.study;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;
import android.view.MotionEvent;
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
        StringBuilder labels=new StringBuilder();
        driver.runOnMainSync(() -> collect(activity.getWindow().getDecorView(),labels));
        fail("Missing visible control: "+prefix+" in "+labels);
    }

    private void collect(View view,StringBuilder labels) {
        if (view instanceof TextView) labels.append(((TextView)view).getText()).append(" | ");
        if (view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) collect(group.getChildAt(i),labels);
        }
    }

    private void swipe(Activity activity, boolean left) {
        driver.waitForIdleSync();
        driver.runOnMainSync(() -> {
            View root=activity.getWindow().getDecorView();
            long now=SystemClock.uptimeMillis()-200;
            for(int i=0;i<=4;i++){
                float x=root.getWidth()*(left?0.82f-i*0.16f:0.18f+i*0.16f);
                int action=i==0?MotionEvent.ACTION_DOWN:i==4?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
                MotionEvent event=MotionEvent.obtain(now,now+50*i,action,x,root.getHeight()*0.52f,0);
                activity.dispatchTouchEvent(event);
                event.recycle();
            }
        });
    }

    @Test public void launchReadAndReturn() {
        Intent start=driver.getTargetContext().getPackageManager()
            .getLaunchIntentForPackage(driver.getTargetContext().getPackageName());
        assertNotNull("Missing app launch intent",start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Instrumentation.ActivityMonitor monitor=driver.addMonitor(StudyActivity.class.getName(),null,false);
        driver.getTargetContext().startActivity(start);
        Activity activity=driver.waitForMonitorWithTimeout(monitor,20000);
        driver.removeMonitor(monitor);
        assertNotNull("The launcher should open the theater",activity);
        try {
            driver.waitForIdleSync();
            expect(activity,"微信剧本目录",false);
            expect(activity,"原阅读书架",false);
            expect(activity,"互动体验",false);
            expect(activity,"自动选挑逗 · 开",false);
            expect(activity,"自动播放 · 开",true);
            expect(activity,"互动体验",true);
            expect(activity,"Rain rattles",false);
            expect(activity,"雨点敲着",false);
            expect(activity,"收起译文",true);
            driver.runOnMainSync(() -> assertNull(find(activity.getWindow().getDecorView(),"雨点敲着")));
            expect(activity,"看译文",true);
            expect(activity,"雨点敲着",false);
            swipe(activity,true);
            expect(activity,"The rain lets up",false);
            expect(activity,"Maya  ·  Oh, absolutely",false);
            swipe(activity,false);
            expect(activity,"Rain rattles",false);
            expect(activity,"菜单",true);
            expect(activity,"剧场",true);
            expect(activity,"复制 AI 剧本提示词",false);
        } finally {
            driver.runOnMainSync(activity::finish);
        }
    }
}
