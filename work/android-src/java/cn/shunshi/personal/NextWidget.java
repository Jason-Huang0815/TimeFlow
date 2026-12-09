package cn.shunshi.personal;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
public class NextWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context,AppWidgetManager manager,int[] ids){TaskSystem.refresh(context,false);}
    @Override public void onEnabled(Context context){TaskSystem.refresh(context,false);}
}
