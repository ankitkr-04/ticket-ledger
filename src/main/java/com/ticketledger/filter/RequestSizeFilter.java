package com.ticketledger.filter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.ticketledger.config.RequestProperties;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.extern.slf4j.Slf4j;

/**
 * Refuses a body that is too large, because neither Tomcat nor Spring limits JSON. If the client does not announce the
 * length, we stop reading at the limit.
 */
@Component
@Order(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1)
@Slf4j
public class RequestSizeFilter extends OncePerRequestFilter {

    private final RequestProperties properties;
    private final HandlerExceptionResolver exceptionResolver;

    public RequestSizeFilter(
            RequestProperties properties,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.properties = properties;
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long limit = limitFor(request.getRequestURI()).toBytes();
        if (request.getContentLengthLong() > limit) {
            exceptionResolver.resolveException(request, response, null, tooLarge(request, limit));
            return;
        }
        chain.doFilter(new LimitedRequest(request, limit), response);
    }

    private DataSize limitFor(String path) {
        if (path.startsWith(RouteConstant.WEBHOOK_PATH + "/")) {
            return properties.maxWebhookSize();
        }
        return path.startsWith(RouteConstant.ADMIN_PATH + "/") ? properties.maxAdminSize() : properties.maxSize();
    }

    /** Logged with the path, because a webhook that we refuse can be a payment that we never hear about. */
    private static ApplicationException tooLarge(HttpServletRequest request, long limit) {
        log.warn("The body of {} {} is larger than {} bytes", request.getMethod(), request.getRequestURI(), limit);
        return new ApplicationException(ErrorCode.REQUEST_TOO_LARGE);
    }

    private static final class LimitedRequest extends HttpServletRequestWrapper {
        private final HttpServletRequest request;
        private final long limit;
        private @Nullable LimitedStream stream;

        LimitedRequest(HttpServletRequest request, long limit) {
            super(request);
            this.request = request;
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            LimitedStream current = stream;
            if (current == null) {
                current = new LimitedStream(request, limit);
                stream = current;
            }
            return current;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(
                    getInputStream(), encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
        }
    }

    private static final class LimitedStream extends ServletInputStream {
        private final HttpServletRequest request;
        private final ServletInputStream body;
        private final long limit;
        private long count;

        LimitedStream(HttpServletRequest request, long limit) throws IOException {
            this.request = request;
            this.body = request.getInputStream();
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = body.read();
            add(value < 0 ? 0 : 1);
            return value;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            int read = body.read(target, offset, length);
            add(Math.max(read, 0));
            return read;
        }

        private void add(int read) {
            count += read;
            if (count > limit) {
                throw tooLarge(request, limit);
            }
        }

        @Override
        public boolean isFinished() {
            return body.isFinished();
        }

        @Override
        public boolean isReady() {
            return body.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            body.setReadListener(listener);
        }
    }
}
