package pl.kmalysiak.notificator.service.ws;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import pl.kmalysiak.notificator.model.GuidResult;
import pl.kmalysiak.notificator.model.NotificationData;
import pl.kmalysiak.notificator.model.UserTokenId;
import pl.kmalysiak.notificator.service.NotificationLogService;
import pl.kmalysiak.notificator.service.NotificationService;
import pl.kmalysiak.notificator.service.UserTokenService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Wiadomości WS w obie strony: co przyjmujemy od klienta i jaki dokładnie tekst wychodzi do gniazda. */
class NotificationHandlerMessageTest {
    private static final NotificationData ND = new NotificationData("falownik", "falownik", "błąd", "1764500000", "error");
    private static final String ND_JSON = "{\"entityFriendlyName\":\"falownik\",\"type\":\"falownik\",\"msg\":\"błąd\",\"timestamp\":\"1764500000\",\"level\":\"error\"}";

    private final UserTokenService userTokenService = mock(UserTokenService.class);
    private final NotificationLogService logService = mock(NotificationLogService.class);
    private final WebSocketSession session = mock(WebSocketSession.class);
    private final NotificationHandler handler = new NotificationHandler(userTokenService, new SessionRegistry(), logService);

    @BeforeEach
    void setUp() {
        Map<String, Object> attributes = new HashMap<>();
        WsSessionUtil.putWsAttributes(attributes, "fcm-123456", new GuidResult(true, "guid", "a@b.pl", ""));
        when(session.getAttributes()).thenReturn(attributes);
        when(session.getId()).thenReturn("s1");
        when(session.isOpen()).thenReturn(true);
    }

    private List<String> sent() throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, atLeast(0)).sendMessage(captor.capture());
        return captor.getAllValues().stream().map(TextMessage::getPayload).toList();
    }

    @Test
    void pongAcceptsLastSeenAsTextAndNumber() throws Exception {
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"pong\",\"lastSeen\":\"1764500000\"}"));
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"pong\",\"lastSeen\":1764500001,\"nowe\":{}}"));

        verify(userTokenService).onPong(new UserTokenId("guid", "fcm-123456"), "1764500000");
        verify(userTokenService).onPong(new UserTokenId("guid", "fcm-123456"), "1764500001");
        assertTrue(sent().isEmpty());
    }

    @Test
    void getNumberRepliesWithNumber() throws Exception {
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"get_number\"}"));

        assertEquals(1, sent().size());
        String json = sent().get(0);
        assertTrue(json.contains("\"type\":\"number\""), json);
        assertTrue(json.matches(".*\"value\":\\d{1,3}[,}].*"), json);
    }

    @Test
    void unknownTypeGetsNoReply() throws Exception {
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"cos\"}"));

        assertTrue(sent().isEmpty());
        verify(userTokenService, never()).onPong(any(), any());
    }

    @Test
    void malformedJsonThrows() {
        assertThrows(Exception.class, () -> handler.handleTextMessage(session, new TextMessage("{\"type\":")));
    }

    /** Klient deduplikuje po hashu treści, więc wiadomość na żywo i z retransmisji musi być identyczna. */
    @Test
    void liveAndReplayedMessagesAreIdentical() throws Exception {
        new NotificationService(handler).sendMessageWsChannel(session, ND);
        when(logService.getRecentSince(any())).thenReturn(List.of(ND));
        handler.afterConnectionEstablished(session);

        assertEquals(List.of(ND_JSON, ND_JSON), sent());
    }
}
