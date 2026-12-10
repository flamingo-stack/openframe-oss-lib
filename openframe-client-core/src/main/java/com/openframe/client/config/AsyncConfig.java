package com.openframe.client.config;

import com.openframe.audit.AuditRecorder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.scheduling.annotation.EnableAsync;

import java.util.concurrent.Executors;

@Configuration
@EnableAsync
public class AsyncConfig {

    public static final String TOOL_INSTALL_EXECUTOR = "toolInstallExecutor";

    @Bean(TOOL_INSTALL_EXECUTOR)
    public AsyncTaskExecutor toolInstallExecutor(AuditRecorder auditRecorder) {
        TaskExecutorAdapter executor = new TaskExecutorAdapter(Executors.newVirtualThreadPerTaskExecutor());
        executor.setTaskDecorator(auditRecorder::wrapInCurrentContext);
        return executor;
    }
}
