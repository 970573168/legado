package io.legado.app.study;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;
import android.os.PowerManager;
import android.os.ParcelFileDescriptor;
import android.view.inspector.WindowInspector;
import android.widget.SeekBar;
import android.widget.ScrollView;
import io.legado.app.data.AppDatabaseKt;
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
        android.util.Log.i("StudySteps",(click?"Click ":"Check ")+prefix);
        long until=SystemClock.uptimeMillis()+15000;
        boolean[] found={false};
        do {
            onUi(() -> {
                View hit=find(activity.getWindow().getDecorView(),prefix);
                found[0]=hit!=null && (!click || hit.performClick());
            });
            if(found[0])return;
            SystemClock.sleep(150);
        } while(SystemClock.uptimeMillis()<until);
        StringBuilder labels=new StringBuilder();
        onUi(() -> collect(activity.getWindow().getDecorView(),labels));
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
        java.util.concurrent.atomic.AtomicBoolean moved=new java.util.concurrent.atomic.AtomicBoolean();
        View rootView=activity.getWindow().getDecorView();
        android.view.ViewTreeObserver.OnDrawListener observe=() -> {
            View text=find(rootView,left?"The rain lets up":"Rain rattles");
            while(text!=null){
                if((left?1:-1)*text.getTranslationX()>0f) moved.set(true);
                text=text.getParent() instanceof View ? (View)text.getParent() : null;
            }
        };
        onUi(() -> rootView.getViewTreeObserver().addOnDrawListener(observe));
        onUi(() -> {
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
        expect(activity,left?"The rain lets up":"Rain rattles",false);
        SystemClock.sleep(500);
        onUi(() -> rootView.getViewTreeObserver().removeOnDrawListener(observe));
        if(android.animation.ValueAnimator.areAnimatorsEnabled())
            assertTrue("Expected visible horizontal motion",moved.get());
    }

    private void tapPreviousWord(Activity activity) {
        driver.waitForIdleSync();
        onUi(() -> {
            TextView line=(TextView)find(activity.getWindow().getDecorView(),"Oh, absolutely");
            assertNotNull(line);
            int offset=line.getText().toString().indexOf("absolutely")+3;
            float x=line.getLayout().getPrimaryHorizontal(offset)+line.getTotalPaddingLeft();
            int row=line.getLayout().getLineForOffset(offset);
            float y=line.getLayout().getLineBaseline(row)+line.getTotalPaddingTop();
            long now=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                MotionEvent event=MotionEvent.obtain(now,now,action,x,y,0);
                line.dispatchTouchEvent(event);
                event.recycle();
            }
        });
        driver.waitForIdleSync();
        // On the clean emulator the dictionary fallback dialog opens.
        SystemClock.sleep(500);
        driver.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        driver.waitForIdleSync();
    }

    private SeekBar slider(View v) {
        if (v instanceof SeekBar) return (SeekBar)v;
        if (v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                SeekBar bar=slider(group.getChildAt(i));
                if(bar!=null)return bar;
            }
        }
        return null;
    }
    private void shell(String command)throws Exception{
        try(ParcelFileDescriptor.AutoCloseInputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(
                driver.getUiAutomation().executeShellCommand(command))){
            while(stream.read()!=-1) { }
        }
    }
    private ScrollView readingView(Activity activity) {
        View v=find(activity.getWindow().getDecorView(),"The rain lets up");
        while(v!=null && !(v instanceof ScrollView))
            v=v.getParent() instanceof View?(View)v.getParent():null;
        assertNotNull(v);
        return (ScrollView)v;
    }
    private void navigationTest(Activity activity) {
        expect(activity,"1/3",false);
        onUi(() -> assertFalse(find(activity.getWindow().getDecorView(),"上一幕").isEnabled()));
        expect(activity,"下一幕",true);
        expect(activity,"2/3",false);
        expect(activity,"The rain lets up",false);
        expect(activity,"下一幕",true);
        expect(activity,"3/3",false);
        onUi(() -> assertFalse(find(activity.getWindow().getDecorView(),"下一幕").isEnabled()));
        expect(activity,"上一幕",true);
        expect(activity,"2/3",false);
        expect(activity,"菜单",true);
        SystemClock.sleep(550);
        assertTrue(AppDatabaseKt.getAppDb().getStudyDao().load("demo-train").getPosition()
            .startsWith("第 2/3 幕 · 已看 3 幕"));
        int[] offset={0};
        onUi(() -> {
            ScrollView scroll=readingView(activity);
            scroll.scrollTo(0,155);
            offset[0]=scroll.getScrollY();
            assertTrue("Expected scrollable demo",offset[0]>0);
        });
        // Leave immediately, without waiting for a delayed scroll save.
        expect(activity,"剧场",true);
        expect(activity,"末班车前的十分钟  ·  第 2/3 幕 · 已看 3 幕",true);
        expect(activity,"The rain lets up",false);
        driver.waitForIdleSync();
        SystemClock.sleep(350);
        onUi(() -> assertEquals(offset[0],readingView(activity).getScrollY()));
        expect(activity,"上一幕",true);
        expect(activity,"1/3",false);
        expect(activity,"Rain rattles",false);
        assertTrue(AppDatabaseKt.getAppDb().getStudyDao().load("demo-train").getPosition()
            .startsWith("第 1/3 幕 · 已看 3 幕"));
    }
    private void screenOffTest(Activity activity)throws Exception{
        expect(activity,"返回英语剧场",true);
        expect(activity,"朗读速度 · 1.00×",true);
        driver.waitForIdleSync();
        onUi(() -> {
            for(View root:WindowInspector.getGlobalWindowViews()){
                SeekBar bar=slider(root);
                if(bar==null)continue;
                assertEquals(275,bar.getMax());
                bar.setProgress(112);
                assertNotNull(find(root,"1.37×"));
                assertTrue(find(root,"应用").performClick());
                return;
            }
            fail("Missing speed slider");
        });
        expect(activity,"朗读速度 · 1.37×",false);
        expect(activity,"自动播放 · 关",true);
        expect(activity,"互动体验",true);
        expect(activity,"暂停",false);
        PowerManager power=activity.getSystemService(PowerManager.class);
        try{
            shell("input keyevent KEYCODE_SLEEP");
            SystemClock.sleep(1200);
            assertFalse("Screen did not switch off",power.isInteractive());
            // The first scene now has 12 utterances. A slow system voice can take
            // more than 25 seconds. Check actual persisted transitions during playback.
            long end=SystemClock.uptimeMillis()+65000;
            String pos="",last="";
            java.util.List<String> cues=new java.util.ArrayList<>();
            do {
                io.legado.app.data.StudyEntry entry=AppDatabaseKt.getAppDb().getStudyDao().load("demo-train");
                pos=entry.getPosition();
                if(pos.startsWith("第 2/3 幕"))break;
                String[] cursor=entry.getCheckpoint().split("\n")[4].split("\\|");
                String current=cursor[2]+"/"+cursor[3];
                if(!current.equals(last)){
                    last=current;
                    if(!cursor[2].equals("NARRATE"))cues.add(current);
                }
                SystemClock.sleep(100);
            }while(SystemClock.uptimeMillis()<end);
            assertTrue("No automatic jump with screen off: "+pos+" "+last+" "+cues,pos.startsWith("第 2/3 幕"));
            assertEquals(java.util.Arrays.asList("OPTION/a","OPTION/b","OPTION/c","REACTION/rb","DELAY/b"),cues);
            assertFalse("Screen woke during playback",power.isInteractive());
        }finally{
            shell("input keyevent KEYCODE_WAKEUP");
            shell("wm dismiss-keyguard");
        }
        expect(activity,"The rain lets up",false);
        expect(activity,"暂停",true);
    }

    private android.widget.EditText editorInput(View view){
        if(view instanceof android.widget.EditText && "学习原文".contentEquals(
                String.valueOf(view.getContentDescription())))return (android.widget.EditText)view;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                android.widget.EditText hit=editorInput(group.getChildAt(i));
                if(hit!=null)return hit;
            }
        }
        return null;
    }
    // Wait for focus before using ClipboardManager. Propagate UI assertion failures
    // back to the test thread, where the runner can report the failing line.
    private void onUi(Runnable action){
        Throwable[] failure={null};
        driver.runOnMainSync(() -> {
            try { action.run(); } catch(Throwable t){ failure[0]=t; }
        });
        if(failure[0]!=null)throw new AssertionError("UI operation failed",failure[0]);
    }
    private void editAndLock(Activity activity,String raw,boolean editing){
        expect(activity,editing?"解锁编辑":"粘贴学习",true);
        driver.waitForIdleSync();
        android.widget.EditText[] field={null};
        long until=SystemClock.uptimeMillis()+10000;
        do{
            onUi(() -> {
                for(View root:WindowInspector.getGlobalWindowViews()){
                    if(!root.hasWindowFocus())continue;
                    android.widget.EditText input=editorInput(root);
                    if(input!=null && input.isShown())field[0]=input;
                }
            });
            if(field[0]!=null)break;
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<until);
        assertNotNull("Missing paste editor",field[0]);
        android.widget.EditText input=field[0];
        if(!editing){
            onUi(() -> {
                assertEquals("",input.getText().toString());
                activity.getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("demo",raw));
            });
            driver.waitForIdleSync();
            onUi(() -> assertTrue(input.getRootView().findViewById(android.R.id.button3).performClick()));
        }
        onUi(() -> {
            assertEquals(raw,input.getText().toString());
            if(editing)input.append("\nNew sentence.");
            assertTrue(input.getRootView().findViewById(android.R.id.button1).performClick());
        });
    }
    private void pasteTest(Activity activity){
        String raw="**1. check in**\n办理入住\n\n情境：在前台。\nWe can check in now.\n现在能办理入住了。";
        editAndLock(activity,raw,false);
        expect(activity,"1. check in",false);
        expect(activity,"办理入住",false);
        expect(activity,"We can check in now.",false);
        expect(activity,"1/2",false);
        expect(activity,"播放",false);
        onUi(() -> {
            View root=activity.getWindow().getDecorView();
            assertNull(editorInput(root));
            View line=find(root,"We can check in now.");
            assertTrue(line.isClickable() && line.isLongClickable());
        });
        expect(activity,"收起中文",true);
        onUi(() -> assertNull(find(activity.getWindow().getDecorView(),"办理入住")));
        expect(activity,"看中文",true);
        expect(activity,"办理入住",false);
        expect(activity,"菜单",true);
        expect(activity,"框选",true);
        onUi(() -> assertTrue(((TextView)find(activity.getWindow().getDecorView(),
            "We can check in now.")).isTextSelectable()));
        expect(activity,"退出框选",true);
        expect(activity,"隐藏中文",true);
        onUi(() -> assertNull(find(activity.getWindow().getDecorView(),"办理入住")));
        expect(activity,"显示中文",true);
        onUi(() -> {
            View menu=find(activity.getWindow().getDecorView(),"解锁编辑");
            View dock=(View)menu.getParent();
            assertTrue(find(dock,"收起").performClick());
        });
        editAndLock(activity,raw,true);
        expect(activity,"New sentence.",false);
        expect(activity,"1/3",false);
        expect(activity,"剧场",true);
        expect(activity,"check in  ·  文本 · 1/3",true);
        expect(activity,"New sentence.",false);
        expect(activity,"剧场",true);
        assertEquals(1,AppDatabaseKt.getAppDb().getStudyDao().shelf().size());
        assertTrue(AppDatabaseKt.getAppDb().getStudyDao().recent().isEmpty());
    }

    @Test public void launchReadAndReturn() throws Exception {
        driver.getTargetContext().getSharedPreferences("study",0).edit()
            .putString("engine",driver.getContext().getPackageName()).commit();
        Intent start=driver.getTargetContext().getPackageManager()
            .getLaunchIntentForPackage(driver.getTargetContext().getPackageName());
        assertNotNull("Missing app launch intent",start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Instrumentation.ActivityMonitor monitor=driver.addMonitor(StudyActivity.class.getName(),null,false);
        driver.getTargetContext().startActivity(start);
        Activity activity=driver.waitForMonitorWithTimeout(monitor,45000);
        driver.removeMonitor(monitor);
        assertNotNull("The launcher should open the theater",activity);
        try {
            driver.waitForIdleSync();
            expect(activity,"微信剧本目录",false);
            expect(activity,"原阅读书架",false);
            expect(activity,"互动体验",false);
            expect(activity,"自动选挑逗 · 开",false);
            expect(activity,"自动播放 · 开",true);
            pasteTest(activity);
            expect(activity,"互动体验",true);
            expect(activity,"Rain rattles",false);
            expect(activity,"雨点敲着",false);
            expect(activity,"收起译文",true);
            onUi(() -> assertNull(find(activity.getWindow().getDecorView(),"雨点敲着")));
            expect(activity,"看译文",true);
            expect(activity,"雨点敲着",false);
            expect(activity,"这样说 · 保守",false);
            expect(activity,"这样说 · 走心",true);
            expect(activity,"✓ 已选 · 走心",false);
            expect(activity,"这样说 · 保守",false);
            expect(activity,"这样说 · 挑逗",true);
            expect(activity,"✓ 已选 · 挑逗",false);
            expect(activity,"这样说 · 走心",false);
            expect(activity,"Oh, absolutely",false);
            swipe(activity,true);
            expect(activity,"The rain lets up",false);
            expect(activity,"Oh, absolutely",false);
            SystemClock.sleep(450);
            tapPreviousWord(activity);
            swipe(activity,false);
            expect(activity,"Rain rattles",false);
            navigationTest(activity);
            expect(activity,"剧场",true);
            expect(activity,"复制 AI 剧本提示词",false);
            expect(activity,"最近查词",true);
            expect(activity,"absolutely",false);
            onUi(() -> assertEquals("absolutely",
                ((TextView)find(activity.getWindow().getDecorView(),"absolutely")).getText().toString()));
            screenOffTest(activity);
        } finally {
            onUi(activity::finish);
        }
    }
}
