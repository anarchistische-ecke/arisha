package ru.vzljot.platform.administration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Export work, observations and delivery each retain an independent bounded thread. */
@Configuration(proxyBeanMethods = false)
class OperationalScheduling {
    @Bean(name = "taskScheduler")
    ThreadPoolTaskScheduler taskScheduler() { return scheduler("application-scheduled-"); }

    @Bean(name = "operationalTelemetryScheduler")
    ThreadPoolTaskScheduler telemetryScheduler() { return scheduler("operational-sample-"); }

    @Bean(name = "operationalAlertScheduler")
    ThreadPoolTaskScheduler alertScheduler() { return scheduler("operational-alert-"); }

    @Bean
    ThreadPoolTaskScheduler tgk01Scheduler() { return scheduler("tgk01-comparison-"); }

    @Bean
    ThreadPoolTaskScheduler verificationCommandScheduler() { return scheduler("verification-command-"); }

    @Bean
    ThreadPoolTaskScheduler reassignmentCommandScheduler() { return scheduler("reassignment-command-"); }

    private static ThreadPoolTaskScheduler scheduler(String prefix) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix(prefix);
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.setAwaitTerminationSeconds(5);
        return scheduler;
    }
}
