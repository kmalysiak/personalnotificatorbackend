package pl.kmalysiak.notificator.utils;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import pl.kmalysiak.notificator.dto.*;
import pl.kmalysiak.notificator.model.NotificationData;
import pl.kmalysiak.notificator.model.entity.HaEntity;
import pl.kmalysiak.notificator.rabbit.model.EventNotification;
import pl.kmalysiak.notificator.service.HaEventService;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dokładny kształt JSON-a, na którym polegają apka (WS), Home Assistant (RabbitMQ) i historia w kolumnie
 * {@code ha_entity.payload}. Spisane na Jacksonie 2, przed przejściem na 3 - oczekiwań nie zmieniać przy
 * podnoszeniu biblioteki. Celowo bez importów Jacksona.
 */
class JsonContractTest {

    private static EventNotification event(String json) {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("rk");
        props.setReceivedExchange("ex");
        return EventNotification.fromMessage(new Message(json.getBytes(StandardCharsets.UTF_8), props));
    }

    // ---- serwer -> apka (WS) ----

    @Test
    void notificationKeepsFieldOrderWithoutExtraEscaping() {
        assertEquals("{\"entityFriendlyName\":\"pompa błąd\",\"type\":\"pompa/awaria\",\"msg\":\"a \\\"b\\\"\\nż\",\"timestamp\":\"1764500000\",\"level\":\"error\"}",
                CustomObjectMapper.writeValueAsString(new NotificationData("pompa błąd", "pompa/awaria", "a \"b\"\nż", "1764500000", "error")));
        assertEquals("{\"entityFriendlyName\":null,\"type\":null,\"msg\":null,\"timestamp\":null,\"level\":\"info\"}",
                CustomObjectMapper.writeValueAsString(new NotificationData(null, null, null, null)));
    }

    @Test
    void heatPumpSnapshot() {
        HaierHeatPumpDto dto = new HaierHeatPumpDto();
        dto.setTimestamp(LocalDateTime.of(2024, 1, 15, 14, 30));
        dto.setErrors(List.of(new FieldError("f", "c")));
        dto.setOperationalStatus(new DictValue("26", "praca"));
        dto.setR141LsbErrorCodeAlt(new DictValue("0", null));
        dto.setDefrostR156Bit4(true);
        dto.setThreeWayValveToCh(false);
        dto.setFan1Rpm(new BigDecimal("120.0"));
        dto.setUptime(new BigDecimal("1E+3"));
        dto.setCopEstimated(new BigDecimal("3.10"));

        String json = CustomObjectMapper.writeValueAsString(new WsEnvelopeDeviceStatus<>("haier_snapshot", dto));

        assertTrue(json.startsWith("{\"msgType\":\"haier_snapshot\",\"payload\":{\"timestamp\":\"2024-01-15T14:30:00\",\"comment\":null,"
                + "\"errors\":[{\"field\":\"f\",\"comment\":\"c\"}],\"operationalStatus\":{\"kod\":\"26\",\"value\":\"praca\"},\"heatPumpMode\":null,"), json);
        assertTrue(json.contains("\"r141LsbErrorCodeAlt\":{\"kod\":\"0\",\"value\":null}"), json);
        assertTrue(json.contains("\"defrostR156Bit4\":true") && json.contains("\"threeWayValveToCh\":false"), json);
        assertTrue(json.contains("\"fan1Rpm\":120.0,") && json.contains("\"uptime\":1E+3,") && json.contains("\"copEstimated\":3.10,"), json);
    }

    @Test
    void pvSnapshot() {
        PvInverterDto dto = new PvInverterDto();
        dto.setTimestamp(LocalDateTime.of(2026, 11, 23, 12, 7, 24, 950_000_000));
        dto.setPv1Power(new BigDecimal("0.000"));
        dto.setRunningStateCode(163);
        dto.setInverterOnline(true);

        String json = CustomObjectMapper.writeValueAsString(new WsEnvelopeDeviceStatus<>("pv_snapshot", dto));

        assertTrue(json.startsWith("{\"msgType\":\"pv_snapshot\",\"payload\":{\"timestamp\":\"2026-11-23T12:07:24.95\",\"dataTimestamp\":null,"
                + "\"generationPower\":null,\"pv1Power\":0.000,\"pv2Power\":null,"), json);
        assertTrue(json.contains("\"runningStateCode\":163,") && json.contains("\"inverterOnline\":true,"), json);
    }

    // ---- HA -> serwer (RabbitMQ) ----

    @Test
    void haEvent() {
        String json = "{\"entity_id\":\"sensor.x\",\"state\":\"16.0\",\"timestamp\":\"2026-01-10T16:38:03.312727+00:00\","
                + "\"nowePole\":{\"a\":[1]},\"attributes\":{\"unit_of_measurement\":\"°C\",\"n\":1.5,\"i\":7,\"b\":true,\"z\":null}}";
        EventNotification en = event(json);

        assertEquals("sensor.x", en.getEntityId());
        assertEquals("16.0", en.getState());
        assertEquals(LocalDateTime.parse("2026-01-10T17:38:03.312727"), en.getTimestamp());
        assertEquals("°C", en.getUnitOfMeasurement());
        assertEquals(1.5, en.getAttributes().get("n"));
        assertEquals(7, en.getAttributes().get("i"));
        assertEquals(true, en.getAttributes().get("b"));
        assertTrue(en.getAttributes().containsKey("z"));
        assertEquals(json, en.getPayload());
        assertEquals("rk", en.getReceivedRoutingKey());
        assertEquals("ex", en.getReceivedExchange());
    }

    @Test
    void haEventTimestampAndStateFormats() {
        assertEquals(LocalDateTime.parse("2026-07-10T18:00:00"), event("{\"timestamp\":\"2026-07-10T16:00:00Z\"}").getTimestamp());
        assertEquals(LocalDateTime.parse("2026-01-10T16:38:03"), event("{\"timestamp\":\"2026-01-10T16:38:03\"}").getTimestamp());
        assertNull(event("{\"timestamp\":null}").getTimestamp());
        // stan jako liczba/boolean, a nie tekst
        assertEquals("16.0", event("{\"state\":16.0}").getState());
        assertEquals("true", event("{\"state\":true}").getState());
        assertNull(event("{\"state\":null}").getState());
        assertNull(event("{}").getUnitOfMeasurement());
    }

    @Test
    void haEventWithTrailingDataIsNotLost() {
        assertEquals("on", event("{\"state\":\"on\"} \n {\"smieci\":1}").getState());
    }

    @Test
    void malformedEventThrows() {
        assertThrows(Exception.class, () -> event("{\"state\":"));
        assertThrows(Exception.class, () -> event("{\"timestamp\":\"wczoraj\"}"));
    }

    // ---- historia w ha_entity.payload ----

    @Test
    void payloadHistory() {
        assertEquals("[\"{\\\"u\\\":\\\"a/b\\\",\\\"s\\\":\\\"ż\\\"}\"]", HaEventService.addValue(null, "{\"u\":\"a/b\",\"s\":\"ż\"}", 3));
        assertEquals("[\"a\"]", HaEventService.addValue("", "a", 3));
        assertEquals("[\"b\",\"c\",\"d\"]", HaEventService.addValue("[\"a\",\"b\",\"c\"]", "d", 3));
        assertEquals("[\"a\",null]", HaEventService.addValue("[\"a\"]", null, 3));
        // uszkodzona historia zaczyna się od nowa
        assertEquals("[\"d\"]", HaEventService.addValue("{zepsute", "d", 3));
    }

    // ---- encja -> DTO ----

    @Test
    void entityToDtoKeepsAllFields() {
        HaEntity e = new HaEntity();
        e.setId(5L);
        e.setEntityId("sensor.x");
        e.setNotificationTemplateId(7L);
        e.setNotifyMobile(true);
        e.setReceivedCount(9L);
        e.setPayloadHistCount(20);
        e.setCurrState("16.0");
        e.setPayload("[\"{\\\"a\\\":1}\"]");
        e.setRecipientEmails("a@b.pl, c@d.pl");
        // nanosekundy nie mogą zginąć - od różnicy znaczników zależy throttling
        e.setCurrTimestamp(LocalDateTime.of(2026, 1, 10, 16, 38, 3, 123_456_789));
        e.setPrevTimestamp(LocalDateTime.of(2026, 1, 10, 16, 0));

        HaEntityDto dto = CustomObjectMapper.mapObject(e, HaEntityDto.class);

        assertEquals(5L, dto.getId());
        assertEquals("sensor.x", dto.getEntityId());
        assertEquals(7L, dto.getNotificationTemplateId());
        assertEquals(true, dto.getNotifyMobile());
        assertEquals(9L, dto.getReceivedCount());
        assertEquals(20, dto.getPayloadHistCount());
        assertEquals("16.0", dto.getCurrState());
        assertEquals(e.getPayload(), dto.getPayload());
        assertEquals(2, dto.getRecipientEmailsAsSet().size());
        assertEquals(e.getCurrTimestamp(), dto.getCurrTimestamp());
        assertEquals(e.getPrevTimestamp(), dto.getPrevTimestamp());
        assertNull(dto.getLastNotified());

        String json = CustomObjectMapper.writeValueAsString(dto);
        assertFalse(json.contains("utcTimestamp") || json.contains("AsSet"), json);
    }
}
