package com.ticketledger.config.jobs;

import java.util.concurrent.Executor;

import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.boot.task.SimpleAsyncTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

import com.ticketledger.exception.AsyncExceptionHandler;
import com.ticketledger.exception.JobFailureHandler;
import com.ticketledger.service.context.LogId;

import lombok.RequiredArgsConstructor;

@EnableAsync
@Configuration
@RequiredArgsConstructor
public class AsyncConfig implements AsyncConfigurer {
    private final AsyncExceptionHandler asyncExceptionHandler;
    private final WorkAfterCommit workAfterCommit;

    @Override
    public Executor getAsyncExecutor() {
        return workAfterCommit::runOrDrop;
    }

    /** The ID goes around the whole run, so also around its job lock and the line about its failure. */
    @Bean
    static SimpleAsyncTaskSchedulerCustomizer jobs() {
        return scheduler -> {
            scheduler.setErrorHandler(new JobFailureHandler());
            scheduler.setTaskDecorator(LogId::newForEachRun);
        };
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return asyncExceptionHandler;
    }
}
