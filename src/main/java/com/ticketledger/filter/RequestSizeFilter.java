package com.ticketledger.filter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.ticketledger.config.properties.RequestProperties;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.extern.slf4j.Slf4j;

/**
 * Reads the whole body before anybody looks at the login, and hands it on from memory. Otherwise a client could send its
 * head while the session is open, and the rest after the user has logged out everywhere.
 *
 * <p>Refuses a body that is too large, because neither Tomcat nor Spring limits JSON, and one that comes too slowly,
 * because Tomcat limits only the wait for the next byte. This runs for strangers too, so the memory grows with what has
 * really arrived, never with what a client announces.
 */
@Component
@Order(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1)
@Slf4j
public class RequestSizeFilter extends OncePerRequestFilter {

    private static final String REFUSAL = RequestSizeFilter.class.getName() + ".refusal";
    private static final int PART = 8 * 1024;
    private static final byte[] NOTHING = {};
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String FORM_WITH_FILES = "multipart/";

    private final RequestProperties properties;
    private final HandlerExceptionResolver exceptionResolver;

    public RequestSizeFilter(
            RequestProperties properties,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.properties = properties;
        this.exceptionResolver = exceptionResolver;
    }

    /**
     * If Tomcat cannot read on, it has chosen its own error page and ignores what we write. So our answer waits for the
     * dispatch to that page.
     */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getDispatcherType() == DispatcherType.ERROR) {
            if (request.getAttribute(REFUSAL) instanceof ApplicationException refusal) {
                exceptionResolver.resolveException(request, response, null, refusal);
            } else {
                chain.doFilter(request, response);
            }
            return;
        }

        byte[] body;
        try {
            body = isForm(request) ? NOTHING : read(request);
        } catch (ApplicationException refusal) {
            exceptionResolver.resolveException(request, response, null, refusal);
            return;
        } catch (IOException e) {
            boolean isSilent = NestedExceptionUtils.getMostSpecificCause(e) instanceof SocketTimeoutException;
            request.setAttribute(
                    REFUSAL, isSilent ? tooSlow(request) : new ApplicationException(ErrorCode.MALFORMED_REQUEST));
            return;
        }
        chain.doFilter(new RequestInMemory(request, body), response);
    }

    /** No endpoint takes one. It is refused without its body, which would only fill the memory. */
    private static boolean isForm(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null
                && (type.regionMatches(true, 0, FORM, 0, FORM.length())
                        || type.regionMatches(true, 0, FORM_WITH_FILES, 0, FORM_WITH_FILES.length()));
    }

    private byte[] read(HttpServletRequest request) throws IOException {
        long limit = limitFor(request.getRequestURI()).toBytes();
        if (request.getContentLengthLong() > limit) {
            throw tooLarge(request, limit);
        }
        long start = System.nanoTime();
        InputStream arriving = request.getInputStream();
        int first = arriving.read(); // Most requests have no body, and get no buffer.
        requireInTime(request, start);
        if (first < 0) {
            return NOTHING;
        }
        var body = new ByteArrayOutputStream(PART);
        body.write(first);
        byte[] part = new byte[PART];
        for (int count = arriving.read(part); count >= 0; count = arriving.read(part)) {
            requireInTime(request, start);
            if (body.size() + count > limit) {
                throw tooLarge(request, limit);
            }
            body.write(part, 0, count);
        }
        requireInTime(request, start); // The end of a body in chunks can come long after its data.
        return body.toByteArray();
    }

    private void requireInTime(HttpServletRequest request, long start) {
        if (System.nanoTime() - start > properties.maxBodyTime().toNanos()) {
            throw tooSlow(request);
        }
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

    private ApplicationException tooSlow(HttpServletRequest request) {
        log.warn(
                "The body of {} {} takes longer than {}, or nothing more came",
                request.getMethod(),
                request.getRequestURI(),
                properties.maxBodyTime());
        return new ApplicationException(ErrorCode.REQUEST_TOO_SLOW);
    }

    private static final class RequestInMemory extends HttpServletRequestWrapper {
        private final ServletInputStream body;

        RequestInMemory(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new StreamInMemory(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return body;
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(
                    new InputStreamReader(body, encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
        }
    }

    private static final class StreamInMemory extends ServletInputStream {
        private final ByteArrayInputStream body;

        StreamInMemory(byte[] body) {
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return body.read();
        }

        @Override
        public int read(byte[] target, int offset, int length) {
            return body.read(target, offset, length);
        }

        @Override
        public boolean isFinished() {
            return body.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new IllegalStateException("The body is in memory already, so nobody has to wait for it");
        }
    }
}
