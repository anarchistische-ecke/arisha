package ru.vzljot.platform.administration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class OperationalAlertWebhookTest {
    private static final String ENDPOINT = "https://alerts.example.test:8443/incidents";
    private static final String TOKEN = "synthetic-test-token";
    private static final UUID ID = UUID.fromString("53473621-6079-4826-8e9a-e0636b04a36d");
    private static final Instant CREATED_AT = Instant.parse("2026-11-29T19:00:00.123456Z");
    private final HttpClient client = mock(HttpClient.class);
    private final ObjectMapper json = new ObjectMapper();
    private final OperationalAlertWebhook webhook = new OperationalAlertWebhook(ENDPOINT, TOKEN, json, client);

    @Test
    void postsOnlySanitizedTransitionWithStableIdempotencyKey() throws Exception {
        var stream = stubResponse(202);
        deliver();

        var requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(requestCaptor.capture(), any());
        var request = requestCaptor.getValue();
        assertThat(request.uri()).isEqualTo(URI.create(ENDPOINT));
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.timeout()).contains(Duration.ofSeconds(10));
        assertThat(request.headers().firstValue("Authorization")).contains("Bearer " + TOKEN);
        assertThat(request.headers().firstValue("Content-Type")).contains("application/json");
        assertThat(request.headers().firstValue("Idempotency-Key")).contains(ID.toString());
        assertThat(json.readTree(body(request))).isEqualTo(json.readTree("""
            {
              "alertId": "53473621-6079-4826-8e9a-e0636b04a36d",
              "code": "EXPORT_QUEUE_STALE",
              "transition": "OPENED",
              "createdAt": "2026-11-29T19:00:00.123456Z"
            }
            """));
        verify(stream).close();
    }

    @Test
    void rejectsRedirectsAndUnavailableReceivers() throws Exception {
        for (int status : new int[]{302, 401, 429, 503}) {
            stubResponse(status);
            assertThatIllegalStateException().isThrownBy(this::deliver)
                .withMessage("Operational alert webhook delivery failed").withNoCause();
        }
    }

    @Test
    void validatesSettingsWithoutExposingThem() {
        for (String url : new String[]{"http://example.test", "https:/garbage",
                "https://token@example.test", "https://example.test?token=private",
                "https://example.test/#secret", "https://example.test:", "https://example.test:65536",
                "https://example.test:0", "https://invalid host"}) {
            assertThatIllegalArgumentException()
                .isThrownBy(() -> new OperationalAlertWebhook(url, TOKEN, json, client))
                .withMessage("Invalid operational alert webhook URL").withNoCause();
        }
        for (String token : new String[]{"", "secret\r\nInjected: x", "spaces invalid", "x".repeat(513)}) {
            assertThatIllegalArgumentException()
                .isThrownBy(() -> new OperationalAlertWebhook(ENDPOINT, token, json, client))
                .withMessage("Invalid operational alert webhook token").withNoCause();
        }
        assertThatIllegalArgumentException()
            .isThrownBy(() -> webhook.deliver(ID, "private-data", "OPENED", CREATED_AT));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> webhook.deliver(ID, "EXPORT_QUEUE_STALE", "OTHER", CREATED_AT));
        verifyNoInteractions(client);
    }

    @Test
    void sanitizesTransportFailuresAndPreservesInterruption() throws Exception {
        when(client.send(any(), any())).thenThrow(new IOException("private endpoint details"))
            .thenThrow(new InterruptedException("private receiver detail"));
        assertThatIllegalStateException().isThrownBy(this::deliver)
            .withMessage("Operational alert webhook delivery failed").withNoCause();
        try {
            assertThatIllegalStateException().isThrownBy(this::deliver)
                .withMessage("Operational alert webhook delivery failed").withNoCause();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @SuppressWarnings("unchecked")
    private InputStream stubResponse(int status) throws IOException, InterruptedException {
        var response = (HttpResponse<InputStream>) mock(HttpResponse.class);
        var stream = mock(InputStream.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(stream);
        when(client.send(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any()))
            .thenReturn(response);
        return stream;
    }

    private void deliver() {
        webhook.deliver(ID, "EXPORT_QUEUE_STALE", "OPENED", CREATED_AT);
    }

    private static byte[] body(HttpRequest request) throws Exception {
        var received = new CompletableFuture<byte[]>();
        var output = new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            @Override public void onNext(ByteBuffer buffer) {
                var chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                output.writeBytes(chunk);
            }
            @Override public void onError(Throwable error) { received.completeExceptionally(error); }
            @Override public void onComplete() { received.complete(output.toByteArray()); }
        });
        return received.get(2, TimeUnit.SECONDS);
    }
}
