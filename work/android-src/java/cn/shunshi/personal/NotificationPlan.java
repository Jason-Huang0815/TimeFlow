package cn.shunshi.personal;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Selects one new reminder only when its notification window is open. */
public final class NotificationPlan {
    public final TaskRules.Task task;
    public final boolean alert;
    public final int dueCount;
    public final Set<String> remindedKeys;
    private NotificationPlan(TaskRules.Task task,int dueCount,Set<String> keys){this.task=task;this.dueCount=dueCount;this.alert=dueCount>0;this.remindedKeys=keys;}
    public static NotificationPlan decide(List<TaskRules.Task> tasks,Set<String> alreadyReminded,long now,boolean sendDueReminder,boolean canNotify){
        Set<String> keys=new HashSet<>();
        if(!canNotify)return new NotificationPlan(null,0,keys);
        TaskRules.Task firstDue=null;int count=0;
        if(sendDueReminder)for(TaskRules.Task task:tasks){
            if(!TaskRules.reminderDue(task,now)||alreadyReminded.contains(task.reminderKey()))continue;
            if(firstDue==null||task.start<firstDue.start||task.start==firstDue.start&&task.priority>firstDue.priority)firstDue=task;
            keys.add(task.reminderKey());count++;
        }
        return new NotificationPlan(firstDue,count,keys);
    }
    private NotificationPlan(){this(null,0,new HashSet<>());}
}
