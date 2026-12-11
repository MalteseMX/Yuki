package app.maltese.yuki.worker.temporal;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

@ActivityInterface
public interface ScheduleTriggerActivities {

    @ActivityMethod
    void fireSchedule(String userId, String assistantId, String scheduleId);
}
