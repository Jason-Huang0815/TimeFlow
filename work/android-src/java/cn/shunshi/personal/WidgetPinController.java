package cn.shunshi.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import java.util.UUID;
import java.util.function.Consumer;

/** Pinning is only successful after launcher confirmation or an observed new binding. */
public final class WidgetPinController {
    public static final String PINNED="cn.shunshi.personal.WIDGET_PINNED";
    private final Activity activity;
    private final Consumer<String> feedback;
    private final Runnable changed;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String token;
    private int before;
    private long started;
    private boolean dialogOpen;
    private final Runnable timeout=()->check(true);
    public WidgetPinController(Activity activity,Consumer<String> feedback,Runnable changed){this.activity=activity;this.feedback=feedback;this.changed=changed;}
    private ComponentName provider(){return new ComponentName(activity,NextWidget.class);}
    private AppWidgetManager manager(){return AppWidgetManager.getInstance(activity);}
    private int count(){return manager().getAppWidgetIds(provider()).length;}
    private boolean registered(){for(AppWidgetProviderInfo info:manager().getInstalledProvidersForPackage(activity.getPackageName(),null))if(provider().equals(info.provider))return true;return false;}
    private void publish(String message){Store.prefs(activity).edit().putString("widgetPinMessage",message).apply();feedback.accept(message);changed.run();}
    public void start(){
        if(activity.isFinishing())return;
        if(token!=null){publish("已有一个添加请求等待桌面确认，请先完成该请求，或点击「检查桌面卡片」。");return;}
        try{
            if(!registered()){
                // Explicitly enabling an existing declaration prompts a package refresh, without removing any bound widget.
                PackageManager pm=activity.getPackageManager();
                if(pm.getComponentEnabledSetting(provider())!=PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                    pm.setComponentEnabledSetting(provider(),PackageManager.COMPONENT_ENABLED_STATE_ENABLED,PackageManager.DONT_KILL_APP);
            }
            if(!manager().isRequestPinAppWidgetSupported()){
                publish("当前桌面未提供应用内添加功能，请查看检测结果，或在桌面插件列表中添加。");showDiagnostics();return;
            }
            RemoteViews preview=new RemoteViews(activity.getPackageName(),R.layout.next_widget);
            preview.apply(activity,new FrameLayout(activity));
            before=count();token=UUID.randomUUID().toString();started=SystemClock.elapsedRealtime();
            Intent callback=new Intent(activity,TaskReceiver.class).setAction(PINNED).putExtra("requestToken",token);
            PendingIntent success=PendingIntent.getBroadcast(activity,91,callback,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Bundle extras=new Bundle();extras.putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,preview);
            boolean accepted=manager().requestPinAppWidget(provider(),extras,success);
            if(!accepted){token=null;publish("桌面没有接收添加请求。请点击「检查桌面卡片」查看系统识别情况。");showDiagnostics();return;}
            publish("添加请求已交给桌面，等待你在系统窗口中确认；这还不代表卡片已添加。");
            handler.postDelayed(timeout,8000);
        }catch(Exception error){token=null;handler.removeCallbacks(timeout);publish("添加未完成："+error.getClass().getSimpleName()+"。请点击「检查桌面卡片」。");showDiagnostics();}
    }
    public void check(boolean allowDialog){
        if(token==null||activity.isFinishing())return;
        try{
            boolean confirmed=token.equals(Store.prefs(activity).getString("widgetPinSuccessToken",""));
            if(confirmed||count()>before){token=null;handler.removeCallbacks(timeout);TaskSystem.refresh(activity,false);publish("系统已确认添加，请返回桌面查看卡片。");return;}
            if(SystemClock.elapsedRealtime()-started>=8000&&activity.hasWindowFocus()){
                token=null;handler.removeCallbacks(timeout);publish("暂未收到桌面添加确认。可能尚未确认、已取消，或桌面未响应；请查看检测结果。");
                if(allowDialog)showDiagnostics();
            }
        }catch(Exception error){token=null;publish("无法确认添加结果，请点击「检查桌面卡片」。");}
    }
    public String report(){
        String version="";try{version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;}catch(Exception ignored){}
        StringBuilder text=new StringBuilder("顺时 "+version+" · 桌面卡片检测\n");
        try{
            ActivityInfo receiver=activity.getPackageManager().getReceiverInfo(provider(),PackageManager.GET_META_DATA|PackageManager.MATCH_DISABLED_COMPONENTS);
            text.append("安装包内组件：存在\n");
            int setting=activity.getPackageManager().getComponentEnabledSetting(provider());
            boolean enabled=setting==PackageManager.COMPONENT_ENABLED_STATE_ENABLED||setting==PackageManager.COMPONENT_ENABLED_STATE_DEFAULT&&receiver.enabled;
            text.append("组件已启用：").append(enabled?"是":"否").append('\n');
            text.append("系统识别到组件：").append(registered()?"是":"否").append('\n');
            text.append("桌面支持应用内添加：").append(manager().isRequestPinAppWidgetSupported()?"是":"否").append('\n');
            text.append("系统已登记卡片数：").append(count()).append('\n');
            try{new RemoteViews(activity.getPackageName(),R.layout.next_widget).apply(activity,new FrameLayout(activity));text.append("本机布局加载：正常\n");}
            catch(Exception error){text.append("本机布局加载：").append(error.getClass().getSimpleName()).append('\n');}
            ResolveInfo home=activity.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),PackageManager.MATCH_DEFAULT_ONLY);
            text.append("当前桌面：").append(home!=null&&home.activityInfo!=null?home.activityInfo.packageName:"未能读取").append('\n');
        }catch(Exception error){text.append("检测异常：").append(error.getClass().getSimpleName()).append('\n');}
        text.append("设备：").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n');
        text.append("Android：").append(android.os.Build.VERSION.RELEASE).append('\n');
        text.append("最近结果：").append(Store.prefs(activity).getString("widgetPinMessage","尚未请求添加"));
        return text.toString();
    }
    public void showDiagnostics(){
        if(dialogOpen||activity.isFinishing())return;dialogOpen=true;
        final String report=report();
        new AlertDialog.Builder(activity).setTitle("桌面卡片检测")
            .setMessage(report+"\n\n请将检测结果发给开发者。手动添加时，可在桌面编辑页查看「卡片」中的「插件」入口（如有）。")
            .setPositiveButton("复制检测结果",(dialog,which)->{ClipboardManager clipboard=activity.getSystemService(ClipboardManager.class);clipboard.setPrimaryClip(ClipData.newPlainText("顺时桌面卡片检测",report));publish("检测结果已复制，可以粘贴到聊天中。");})
            .setNegativeButton("关闭",null).setOnDismissListener(dialog->{dialogOpen=false;if(token!=null&&SystemClock.elapsedRealtime()-started>=8000){token=null;handler.removeCallbacks(timeout);}}).show();
    }
    public void close(){handler.removeCallbacks(timeout);}
}
