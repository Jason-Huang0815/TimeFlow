package cn.shunshi.personal;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class TaskSystem {
    static final String ALARM="cn.shunshi.personal.ALARM", COMPLETE="cn.shunshi.personal.COMPLETE";
    private static final String REMINDER_CHANNEL="task-reminders", REMINDER_KEY="shunshi-reminder-key";
    private static final int ACTIVE_NOTIFICATION=100, LEGACY_REMINDER_NOTIFICATION=101;
    static PendingIntent open(Context context) {
        Intent intent=new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static PendingIntent completeIntent(Context context, String id,long start) {
        boolean demo=Store.inDemo(context);
        Intent intent=new Intent(context,TaskReceiver.class).setAction(COMPLETE).setData(new Uri.Builder().scheme("shunshi").authority("complete").appendPath(id).appendPath(Long.toString(start)).appendPath(demo?"demo":"live").build())
            .putExtra("taskId",id).putExtra("start",start).putExtra("demo",demo);
        return PendingIntent.getBroadcast(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private static PendingIntent alarmIntent(Context context) {
        return PendingIntent.getBroadcast(context,1,new Intent(context,TaskReceiver.class).setAction(ALARM),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static boolean notificationsAllowed(Context context) {
        return (Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
            && context.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }
    static boolean exactAllowed(Context context) {
        return Build.VERSION.SDK_INT<31||context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }
    private static void channels(Context context) {
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel reminder=new NotificationChannel(REMINDER_CHANNEL,"任务开始提醒",NotificationManager.IMPORTANCE_HIGH);
        reminder.setDescription("仅在开始或出发前提醒，可在系统设置中调整横幅和声音");reminder.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        manager.createNotificationChannel(reminder);
    }
    static String time(TaskRules.Task task) {
        SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.CHINA);
        return clock.format(new Date(task.start)) + "-" + clock.format(new Date(task.end()));
    }
    private static Notification.Builder notification(Context context,String channel,TaskRules.Task task) {
        Notification publicVersion=new Notification.Builder(context,channel).setSmallIcon(R.drawable.ic_notification).setContentTitle("顺时").setContentText("有一项已安排任务").build();
        String details=task.details();
        String compact=time(task)+(details.isEmpty()?"":" · "+details);
        String expanded=time(task)+(details.isEmpty()?"":"\n"+details);
        Notification.Builder builder=new Notification.Builder(context,channel).setSmallIcon(R.drawable.ic_notification).setColor(0xffc67248)
            .setContentTitle(task.displayTitle()).setContentText(compact).setSubText("顺时 · 下一项")
            .setStyle(new Notification.BigTextStyle().setBigContentTitle(task.displayTitle()).bigText(expanded))
            .setContentIntent(open(context))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion)
            .setShowWhen(false).setCategory(Notification.CATEGORY_REMINDER);
        if("flex".equals(task.kind)&&!task.quota)builder.addAction(new Notification.Action.Builder(null,"完成",completeIntent(context,task.id,task.start)).build());
        return builder;
    }
    static synchronized void refresh(Context context, boolean sendDueReminder) {
        long now=System.currentTimeMillis();
        List<TaskRules.Task> tasks=Store.refreshTasks(context,now);
        TaskRules.Task next=TaskRules.next(tasks,now);
        TaskRules.Widget widget=TaskRules.widget(tasks,now,Store.widgetWeather(context,now));
        updateWidgets(context,widget);
        channels(context);
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(REMINDER_CHANNEL);
        boolean allowed=notificationsAllowed(context)&&channel!=null&&channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
        // Migration: remove the old second notification; every new state replaces the same ID below.
        manager.cancel(LEGACY_REMINDER_NOTIFICATION);
        String notifiedKey=Store.inDemo(context)?"demo_notified":"notified";
        Set<String> notified=new HashSet<>(Store.prefs(context).getStringSet(notifiedKey,new HashSet<>()));
        Set<String> currentKeys=new HashSet<>(), upcomingKeys=new HashSet<>();
        for(TaskRules.Task task:tasks)if(!task.done&&!task.cancelled&&!task.locked()&&task.start>0){
            currentKeys.add(task.reminderKey());
            if(task.start>now)upcomingKeys.add(task.reminderKey());
        }
        notified.retainAll(currentKeys);
        NotificationPlan plan=NotificationPlan.decide(tasks,notified,now,sendDueReminder,allowed);
        if(plan.task!=null){
            android.os.Bundle extras=new android.os.Bundle();
            extras.putString(REMINDER_KEY,plan.task.reminderKey());
            Notification.Builder builder=notification(context,REMINDER_CHANNEL,plan.task).setOngoing(false).setAutoCancel(true)
                .addExtras(extras).setTimeoutAfter(Math.max(1000,plan.task.start-now));
            if(plan.dueCount>1)builder.setSubText("顺时 · "+plan.dueCount+" 项任务即将开始");
            else builder.setSubText(now<plan.task.start-5*TaskRules.MINUTE?"顺时 · 快出发":"顺时 · 快开始");
            manager.notify(ACTIVE_NOTIFICATION,builder.build());
            notified.addAll(plan.remindedKeys);
        }else for(android.service.notification.StatusBarNotification active:manager.getActiveNotifications()){
            if(active.getId()==ACTIVE_NOTIFICATION&&(!allowed||
                !upcomingKeys.contains(active.getNotification().extras.getString(REMINDER_KEY))))
                manager.cancel(ACTIVE_NOTIFICATION);
        }
        Store.prefs(context).edit().putStringSet(notifiedKey,notified).remove("lastReminderTask").apply();
        AlarmManager alarms=context.getSystemService(AlarmManager.class);PendingIntent pending=alarmIntent(context);alarms.cancel(pending);
        long boundary=Long.MAX_VALUE;
        if(next!=null&&!next.critical&&next.deadline>0&&"flex".equals(next.kind)){
            long criticalAt=next.deadline-12*60*TaskRules.MINUTE+1;
            if(criticalAt>now)boundary=Math.min(boundary,criticalAt);
        }
        for(TaskRules.Task task:tasks){if(task.done||task.cancelled||task.locked()||task.start<=0||task.end()<=now)continue;
            long reminderAt=task.remindAt();
            if(!notified.contains(task.reminderKey())&&reminderAt>now)boundary=Math.min(boundary,reminderAt);
            if(task.start>now)boundary=Math.min(boundary,task.start);
            if(task.end()>now)boundary=Math.min(boundary,task.end());
        }
        long tick=now-now%TaskRules.MINUTE+TaskRules.MINUTE;
        if(widget.progress>=0&&tick<boundary&&AppWidgetManager.getInstance(context)
            .getAppWidgetIds(new ComponentName(context,NextWidget.class)).length>0){
            // Keep the wake-up reminder independent: a deferred display tick must never replace it.
            PendingIntent display=PendingIntent.getBroadcast(context,3,new Intent(context,TaskReceiver.class)
                .setAction("cn.shunshi.personal.WIDGET_TICK"),PendingIntent.FLAG_IMMUTABLE);
            alarms.set(AlarmManager.RTC,tick,display);
        }
        if(boundary!=Long.MAX_VALUE){boundary=Math.max(boundary+500,now+1000);
            try{if(exactAllowed(context))alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,boundary,pending);
                else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,boundary,pending);
            }catch(SecurityException denied){alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,boundary,pending);}
        }
    }
    private static void updateWidgets(Context context,TaskRules.Widget m){
        AppWidgetManager manager=AppWidgetManager.getInstance(context);
        int[] ids=manager.getAppWidgetIds(new ComponentName(context,NextWidget.class));
        if(ids.length==0)return;
        RemoteViews views=new RemoteViews(context.getPackageName(),R.layout.next_widget);
        views.setTextViewText(R.id.widget_title,m.title);
        views.setTextViewText(R.id.widget_time,m.meta);
        views.setTextViewText(R.id.widget_weather,m.weather);
        views.setTextViewText(R.id.widget_note,m.hint);
        views.setTextViewText(R.id.widget_state,m.status);
        views.setTextViewText(R.id.widget_count,m.footer);
        views.setTextViewText(R.id.widget_done,m.button);
        int tint="water".equals(m.mode)?R.drawable.widget_green:"due".equals(m.mode)?R.drawable.widget_orange:R.drawable.widget_warm;
        views.setInt(R.id.widget_note,"setBackgroundResource",tint);
        views.setInt(R.id.widget_state,"setBackgroundResource",tint);
        int ink="water".equals(m.mode)?0xff4d755c:"due".equals(m.mode)?0xffa84a2e:0xff6b5a47;
        views.setTextColor(R.id.widget_note,ink);
        views.setTextColor(R.id.widget_state,ink);
        views.setViewVisibility(R.id.widget_urgent,m.urgent?View.VISIBLE:View.GONE);
        views.setViewVisibility(R.id.widget_progress,m.progress<0?View.GONE:View.VISIBLE);
        views.setProgressBar(R.id.widget_progress,100,Math.max(0,m.progress),false);
        views.setOnClickPendingIntent(R.id.widget_root,open(context));
        PendingIntent action=open(context);
        if(m.completeId!=null)action=completeIntent(context,m.completeId,m.bookingStart);
        else if("due".equals(m.mode)){
            Intent checkout=new Intent(context,MainActivity.class).setAction("cn.shunshi.personal.CHECKOUT")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            action=PendingIntent.getActivity(context,2,checkout,PendingIntent.FLAG_IMMUTABLE);
        }
        views.setOnClickPendingIntent(R.id.widget_done,action);
        manager.updateAppWidget(ids,views);
    }
    private TaskSystem(){}
}
