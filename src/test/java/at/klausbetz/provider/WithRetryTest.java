package at.klausbetz.provider;

import org.apache.http.conn.ConnectTimeoutException;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WithRetryTest {

    @Test
    void succeedsFirstAttempt() throws IOException {
        assertEquals("ok", Retry.withRetry(() -> "ok", 3));
    }

    @Test
    void succeedsAfterTransientFailures() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        String result = Retry.withRetry(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new IOException("appleid.apple.com:443 failed to respond");
            }
            return "ok";
        }, 3);
        assertEquals("ok", result);
        assertEquals(3, calls.get());
    }

    @Test
    void throwsLastFailureWhenExhausted() {
        AtomicInteger calls = new AtomicInteger();
        IOException e = assertThrows(IOException.class, () -> Retry.withRetry(() -> {
            throw new IOException("failure " + calls.incrementAndGet());
        }, 3));
        assertEquals("failure 3", e.getMessage());
        assertEquals(3, calls.get());
    }

    @Test
    void doesNotRetryTimeoutsSslOrDnsErrors() {
        AtomicInteger timeoutCalls = new AtomicInteger();
        assertThrows(SocketTimeoutException.class, () -> Retry.withRetry(() -> {
            timeoutCalls.incrementAndGet();
            throw new SocketTimeoutException("read timed out");
        }, 3));
        assertEquals(1, timeoutCalls.get());

        AtomicInteger connectCalls = new AtomicInteger();
        assertThrows(ConnectTimeoutException.class, () -> Retry.withRetry(() -> {
            connectCalls.incrementAndGet();
            throw new ConnectTimeoutException("connect timed out");
        }, 3));
        assertEquals(1, connectCalls.get());

        AtomicInteger sslCalls = new AtomicInteger();
        assertThrows(SSLException.class, () -> Retry.withRetry(() -> {
            sslCalls.incrementAndGet();
            throw new SSLException("handshake failed");
        }, 3));
        assertEquals(1, sslCalls.get());

        AtomicInteger dnsCalls = new AtomicInteger();
        assertThrows(UnknownHostException.class, () -> Retry.withRetry(() -> {
            dnsCalls.incrementAndGet();
            throw new UnknownHostException("appleid.apple.com");
        }, 3));
        assertEquals(1, dnsCalls.get());

        assertThrows(IllegalArgumentException.class, () -> Retry.withRetry(() -> "ok", 0));
    }
}
