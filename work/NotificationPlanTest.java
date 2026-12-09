import cn.shunshi.personal.NotificationPlan;
import cn.shunshi.personal.TaskRules;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class NotificationPlanTest {
    static void check(boolean result,String message){if(!result)throw new AssertionError(message);}
    static TaskRules.Task task(String id,long start){TaskRules.Task t=new TaskRules.Task();t.id=id;t.title=id;t.start=start;t.duration=30;t.priority=2;return t;}
    public static void main(String[] args)throws Exception{
        long now=1792890720000L,M=TaskRules.MINUTE;
        Set<String> sent=new HashSet<>();
        TaskRules.Task first=task("first",now+7*M),second=task("second",now+50*M);
        NotificationPlan initial=NotificationPlan.decide(Arrays.asList(first,second),sent,now,true,true);
        check(initial.task==null&&!initial.alert&&initial.remindedKeys.isEmpty(),"Before reminder time there is no persistent entry");
        NotificationPlan due=NotificationPlan.decide(Arrays.asList(first,second),sent,now+2*M,true,true);
        check(due.task==first&&due.alert&&due.dueCount==1,"At reminder time, alert using the same display item");
        check(sent.isEmpty(),"Computing a plan must not consume a reminder before posting succeeds");
        sent.addAll(due.remindedKeys);
        NotificationPlan repeated=NotificationPlan.decide(Arrays.asList(first,second),sent,now+2*M+1000,true,true);
        check(repeated.task==null&&!repeated.alert&&repeated.remindedKeys.isEmpty(),"Refresh after an alert must stay quiet");
        first.done=true;
        NotificationPlan completed=NotificationPlan.decide(Arrays.asList(first,second),sent,now+3*M,true,true);
        check(completed.task==null&&!completed.alert,"Completion does not show the next task");
        second.done=true;
        check(NotificationPlan.decide(Arrays.asList(first,second),sent,now+3*M,true,true).task==null,"No remaining task clears the entry");
        TaskRules.Task a=task("a",now+3*M),b=task("b",now+4*M);
        NotificationPlan simultaneous=NotificationPlan.decide(Arrays.asList(b,a),Collections.emptySet(),now,true,true);
        check(simultaneous.task==a&&simultaneous.alert&&simultaneous.dueCount==2&&simultaneous.remindedKeys.size()==2,"Several due tasks produce one consolidated entry");
        NotificationPlan blocked=NotificationPlan.decide(Arrays.asList(a,b),Collections.emptySet(),now,true,false);
        check(blocked.task==null&&!blocked.alert&&blocked.remindedKeys.isEmpty(),"A blocked channel must not consume reminders");
        NotificationPlan reopened=NotificationPlan.decide(Arrays.asList(a,b),blocked.remindedKeys,now,true,true);
        check(reopened.alert,"Enabling an allowed channel can still deliver reminders within their window");
        Set<String> marked=new HashSet<>(simultaneous.remindedKeys);a.start+=M;
        NotificationPlan rescheduled=NotificationPlan.decide(Arrays.asList(a,b),marked,now,true,true);
        check(rescheduled.alert&&rescheduled.dueCount==1&&rescheduled.task==a,"A rescheduled task has a new reminder key");
        NotificationPlan passive=NotificationPlan.decide(Arrays.asList(a,b),Collections.emptySet(),now,false,true);
        check(passive.task==null&&!passive.alert&&passive.remindedKeys.isEmpty(),"Widget-only refresh is quiet and does not consume reminders");
        check(NotificationPlan.decide(Collections.emptyList(),sent,now,true,true).task==null,"An empty list produces no notification");
        TaskRules.Task rainy=task("rain",now+20*M);
        rainy.commuteMinutes=10;
        check(rainy.remindAt()==now+5*M&&!NotificationPlan.decide(Collections.singletonList(rainy),sent,now+5*M-1,true,true).alert,"Departure threshold is start minus commute minus five minutes");
        NotificationPlan departure=NotificationPlan.decide(Collections.singletonList(rainy),Collections.emptySet(),now+5*M,true,true);
        check(departure.task==rainy&&departure.alert,"Weather departure uses the existing notification before the normal five-minute window");
        check(!NotificationPlan.decide(Collections.singletonList(rainy),departure.remindedKeys,now+15*M,true,true).alert,
            "Earlier weather alert must not repeat at the usual reminder time");
        check(!NotificationPlan.decide(Collections.singletonList(rainy),Collections.emptySet(),rainy.start,true,true).alert,"No reminder after start");
        if(args.length>0){
            java.nio.file.Path source=java.nio.file.Paths.get(args[0]).getParent().getParent().resolve("java/cn/shunshi/personal/TaskSystem.java");
            String code=new String(java.nio.file.Files.readAllBytes(source),java.nio.charset.StandardCharsets.UTF_8);
            check(code.contains(".setOngoing(false).setAutoCancel(true)")&&!code.contains(".setOngoing(true)"),"Native notification is dismissible");
        }
        System.out.println("PASS reminder-only notifications, departure boundaries, repeat prevention and dismissible Android flags");
    }
}
