package pl.kmalysiak.notificator.service.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;
import pl.kmalysiak.notificator.dto.PvInverterDto;
import pl.kmalysiak.notificator.dto.WsEnvelopeDeviceStatus;
import pl.kmalysiak.notificator.service.PvInverterService;

import java.io.IOException;
import java.util.Collection;

/**
 * Co {@code ws.pv.broadcast.interval} ms wysyła aktualny snapshot falownika PV
 * (patrz {@link PvInverterService#getPvData()}) do wszystkich aktywnych sesji WS,
 * zapakowany w {@link WsEnvelopeDeviceStatus} jako {@code msgType="pv_snapshot"}.
 * Dane z chmury FoxESS zmieniają się najwyżej co 5 min - interwał decyduje tylko o tym,
 * jak szybko świeżo połączony klient dostanie pierwszy snapshot.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class PvSnapshotBroadcaster {

    private static final String MSG_TYPE = "pv_snapshot";

    private final SessionRegistry sessionRegistry;
    private final NotificationHandler notificationHandler;
    private final PvInverterService pvInverterService;

    @Scheduled(fixedRateString = "${ws.pv.broadcast.interval:15000}")
    public void broadcastSnapshot() {
        Collection<WebSocketSession> sessions = sessionRegistry.getAll();
        if (sessions.isEmpty()) return;

        PvInverterDto dto;
        try {
            dto = pvInverterService.getPvData();
        } catch (Exception e) {
            log.error("Nie udało się zbudować snapshotu PV - pomijam ten cykl broadcastu", e);
            return;
        }

        WsEnvelopeDeviceStatus<PvInverterDto> envelope = new WsEnvelopeDeviceStatus<>(MSG_TYPE, dto);

        int sent = 0;
        for (WebSocketSession session : sessions) {
            try {
                notificationHandler.sendMessage(session, envelope);
                sent++;
            } catch (IOException e) {
                log.error("Błąd broadcastu snapshotu PV do session={}", session.getId(), e);
            }
        }

        log.trace("Wysłano snapshot PV do {}/{} klientów", sent, sessions.size());
    }
}
