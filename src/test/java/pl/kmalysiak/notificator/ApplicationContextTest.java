package pl.kmalysiak.notificator;

import com.google.firebase.FirebaseApp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pl.kmalysiak.notificator.model.GuidResult;
import pl.kmalysiak.notificator.model.NotificationData;
import pl.kmalysiak.notificator.model.UserToken;
import pl.kmalysiak.notificator.model.UserTokenId;
import pl.kmalysiak.notificator.model.entity.DictionaryEntity;
import pl.kmalysiak.notificator.rabbit.RabbitPublisher;
import pl.kmalysiak.notificator.rabbit.model.SingleUidNotification;
import pl.kmalysiak.notificator.repo.DictionaryRepo;
import pl.kmalysiak.notificator.repo.NotificationLogRepo;
import pl.kmalysiak.notificator.repo.UserTokenRepository;
import pl.kmalysiak.notificator.service.NotificationLogService;
import pl.kmalysiak.notificator.service.NotificationMapper;
import pl.kmalysiak.notificator.service.TokenVerifierService;
import pl.kmalysiak.notificator.utils.TimeZoneUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Start całej aplikacji na H2, bez Rabbita i Firebase. Wyłapuje to, czego kompilator nie widzi przy podnoszeniu
 * Springa: zignorowane {@code @PostConstruct}, brak CacheManagera, zapytania JPA, JSON w REST/AMQP, handshake WS.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ctx;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "firebase.project-id=test", "firebase.credentials=brak.json", "admin.email=a@b.pl",
        // port, na którym nic nie słucha - kontenery Rabbita tylko ponawiają połączenie w tle
        "rabbit.host=127.0.0.1", "rabbit.port=1", "rabbit.user=x", "rabbit.pass=x",
        "ws.broadcast.interval=60000"
})
class ApplicationContextTest {
    @MockitoBean
    FirebaseApp firebaseApp;
    @MockitoBean
    TokenVerifierService verifier;
    @MockitoBean
    RabbitPublisher rabbitPublisher;

    @Autowired
    NotificationLogService logService;
    @Autowired
    NotificationLogRepo logRepo;
    @Autowired
    UserTokenRepository userTokenRepo;
    @Autowired
    DictionaryRepo dictionaryRepo;
    @Autowired
    NotificationMapper mapper;
    @Autowired
    MessageConverter messageConverter;
    @Autowired
    AmqpAdmin amqpAdmin; // bez niego kolejki i exchange nie byłyby deklarowane
    @Value("${local.server.port}")
    int port;

    @BeforeEach
    void setUp() {
        when(verifier.verifyAndGetUid(any())).thenReturn(new GuidResult(true, "guid", "a@b.pl", ""));
    }

    @Test
    void postConstructRegistersDictFunctionInTemplates() {
        DictionaryEntity d = new DictionaryEntity();
        d.setDictNum(1);
        d.setCode("16");
        d.setValue("postój");
        dictionaryRepo.save(d);

        assertEquals("postój", mapper.render("${dict(1, '16.0')}", Map.of()).msg());
    }

    @Test
    void notificationLogIsTrimmedAndCached() {
        for (int i = 0; i < 505; i++) {
            logService.addToLog(new NotificationData("e" + i, "t", "m", TimeZoneUtils.epochSecondsNowStr(), "info"), "all");
        }

        assertEquals(500, logRepo.count());
        assertTrue(logRepo.findAll().stream().anyMatch(e -> "e504".equals(e.getEntityFriendlyName())));
        assertSame(logService.getLog("all"), logService.getLog("all"));
        assertTrue(logService.hasPendingSince(TimeZoneUtils.getLocalDateTimeNow(), 120));
    }

    @Test
    void userTokenWithCompositeKeyIsFoundByWakeUpQuery() {
        LocalDateTime now = TimeZoneUtils.getLocalDateTimeNow();
        UserTokenId id = new UserTokenId("guid-offline", "fcm-offline");
        UserToken token = new UserToken(id, "a@b.pl", now);
        token.setConnectionLostAt(now.minusMinutes(1));
        userTokenRepo.save(token);

        assertTrue(userTokenRepo.findById(id).isPresent());
        assertTrue(userTokenRepo.findDisconnectedForWakeUp(now.minusMinutes(30), now).stream()
                .anyMatch(t -> t.getUserTokenId().equals(id)));
    }

    @Test
    void amqpConverterRoundTripsMessage() {
        SingleUidNotification original = new SingleUidNotification("uid", "zażółć");
        MessageProperties props = new MessageProperties();
        Message message = messageConverter.toMessage(original, props);
        // jak przy @RabbitListener: typ bierze się z parametru metody
        message.getMessageProperties().setInferredArgumentType(SingleUidNotification.class);

        assertEquals("{\"uid\":\"uid\",\"msg\":\"zażółć\"}", new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(original, messageConverter.fromMessage(message));
    }

    @Test
    void restRegisterSavesTokenAndKeepsResponseFieldNames() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/register"))
                    .header("Authorization", "Bearer x").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"fcmToken\":\"fcm-rest\",\"nieznanePole\":1}")).build(), HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode(), response.body());
            // nazwy pól (z literówką) są częścią kontraktu z apką; kolejność nieistotna
            assertTrue(response.body().contains("\"isRegister\":true"), response.body());
            assertTrue(response.body().contains("\"errrorDesc\":\"\""), response.body());
            assertTrue(userTokenRepo.findById(new UserTokenId("guid", "fcm-rest")).isPresent());
        }
    }

    @Test
    void webSocketHandshakeAndReply() throws Exception {
        CompletableFuture<String> number = new CompletableFuture<>();
        try (HttpClient client = HttpClient.newHttpClient()) {
            WebSocket ws = client.newWebSocketBuilder()
                    .header("Authorization", "Bearer x").header("X-FCM-Token", "fcm-ws")
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws/notifications"), new WebSocket.Listener() {
                        private final StringBuilder buffer = new StringBuilder();

                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            buffer.append(data);
                            if (last) {
                                if (buffer.indexOf("\"number\"") >= 0) number.complete(buffer.toString());
                                buffer.setLength(0);
                            }
                            webSocket.request(1);
                            return null;
                        }
                    }).get(10, TimeUnit.SECONDS);
            ws.sendText("{\"type\":\"get_number\"}", true).get(10, TimeUnit.SECONDS);

            assertTrue(number.get(10, TimeUnit.SECONDS).contains("\"value\""));
            ws.abort();
        }
    }
}
