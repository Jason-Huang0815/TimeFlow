package cn.shunshi.personal;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class TaskReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){
        if(TaskSystem.COMPLETE.equals(intent.getAction())){
            String error=Store.completeBooking(context,intent.getStringExtra("taskId"),intent.getLongExtra("start",-1),intent.getBooleanExtra("demo",false));
            if(!error.isEmpty())android.widget.Toast.makeText(context,error,android.widget.Toast.LENGTH_SHORT).show();
        }
        if(WidgetPinController.PINNED.equals(intent.getAction())){
            String token=intent.getStringExtra("requestToken");
            if(token!=null)Store.prefs(context).edit().putString("widgetPinSuccessToken",token).putString("widgetPinMessage","系统已确认添加，请返回桌面查看卡片。").apply();
            context.sendBroadcast(new Intent(Store.CHANGED).setPackage(context.getPackageName()));
        }
        CapsuleFeedJob.schedule(context);
        TaskSystem.refresh(context,true);
    }
}
