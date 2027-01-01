package com.ticketledger.config;

import java.util.concurrent.Executor;

import org.jspecify.annotations.Nullable;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.boot.task.SimpleAsyncTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

import com.ticketledger.exception.AsyncExceptionHandler;
import com.ticketledger.exception.JobFailureHandler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@EnableAsync
@Configuration
@Slf4j
@RequiredArgsConstructor
public class AsyncConfig implements AsyncConfigurer {
    private static final String THREAD_NAME_PREFIX = "async-vt-";
    private final AsyncExceptionHandler asyncExceptionHandler;

    @Override
    public @Nullable Executor getAsyncExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor(THREAD_NAME_PREFIX);
        executor.setVirtualThreads(true);

        return executor;
    }

    @Bean
    static SimpleAsyncTaskSchedulerCustomizer jobFailures() {
        return scheduler -> scheduler.setErrorHandler(new JobFailureHandler());
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return asyncExceptionHandler;
    }
}
