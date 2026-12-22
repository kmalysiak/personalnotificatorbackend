package pl.kmalysiak.notificator.service;

import org.junit.jupiter.api.Test;
import pl.kmalysiak.notificator.dto.PvInverterDto;
import pl.kmalysiak.notificator.model.entity.HaEntity;
import pl.kmalysiak.notificator.repo.HaEntityRepo;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static pl.kmalysiak.notificator.service.PvInverterService.*;

class PvInverterServiceTest {

    private final HaEntityRepo repo = mock(HaEntityRepo.class);
    private final PvInverterService service = new PvInverterService(repo);

    private static HaEntity entity(String id, String state, LocalDateTime ts) {
        HaEntity e = new HaEntity();
        e.setEntityId(id);
        e.setCurrState(state);
        e.setCurrTimestamp(ts);
        return e;
    }

    @Test
    void dayValuesAreParsedAndAttributesTakenFromLatestPayloadEntry() {
        LocalDateTime t1 = LocalDateTime.of(2026, 11, 23, 12, 8, 28);
        HaEntity inverter = entity(ENTITY_INVERTER, "on-line", t1.minusHours(5));
        inverter.setPayload("[\"{\\\"state\\\": \\\"off-line\\\", \\\"attributes\\\": {\\\"deviceType\\\": \\\"OLD\\\"}}\","
                + "\"{\\\"state\\\": \\\"on-line\\\", \\\"attributes\\\": {\\\"deviceType\\\": \\\"T8\\\", "
                + "\\\"masterVersion\\\": \\\"3.34\\\", \\\"deviceSN\\\": \\\"SECRET\\\", "
                + "\\\"lastCloudSync\\\": \\\"2026-11-23T07:37:45.478773\\\"}}\"]");
        HaEntity update = entity(ENTITY_CLOUD_UPDATE, "off", null);
        update.setPayload("[\"{\\\"attributes\\\": {\\\"installed_version\\\": \\\"v0.61.1\\\"}}\"]");

        when(repo.findByEntityIdIn(anyList())).thenReturn(List.of(
                entity(ENTITY_GENERATION_POWER, "0.692", t1),
                entity(ENTITY_ENERGY_GENERATED, "0.6", t1.minusMinutes(11)),
                entity(ENTITY_RUNNING_STATE, "163: on-grid", t1.minusHours(4)),
                entity(ENTITY_R_VOLT, "241.2", t1),
                entity(ENTITY_S_VOLT, "243.0", t1),
                entity(ENTITY_T_VOLT, "unknown", t1),
                inverter, update));

        PvInverterDto dto = service.getPvData();

        assertEquals(new BigDecimal("0.692"), dto.getGenerationPower());
        assertEquals(new BigDecimal("0.6"), dto.getEnergyGeneratedToday());
        assertEquals(163, dto.getRunningStateCode());
        assertEquals("on-grid", dto.getRunningStateName());
        assertEquals("ok", dto.getRunningStateLevel());
        assertTrue(dto.getInverterOnline());
        assertNull(dto.getGridVoltageL3());
        assertEquals(new BigDecimal("243.0"), dto.getGridVoltageMax());
        assertEquals(t1, dto.getDataTimestamp());
        assertEquals("T8", dto.getDeviceType());
        assertEquals("3.34", dto.getMasterVersion());
        assertFalse(dto.getIntegrationUpdateAvailable());
        assertEquals("v0.61.1", dto.getIntegrationVersion());
        assertEquals(LocalDateTime.of(2026, 11, 23, 7, 37, 45, 478773000), dto.getLastCloudSync());
        // encji pochodnych jeszcze nie ma w HA -> null, bez błędów
        assertNull(dto.getGridVoltageMaxToday());
        assertNull(dto.getShutdownActive());
        assertNull(dto.getShutdownsToday());
        assertNull(dto.getShutdownsMonth());
        assertNull(dto.getSpecificYieldToday());
        assertNull(dto.getEastSharePercent());
    }

    @Test
    void derivedEntitiesAreUsedOnceTheyExistInHa() {
        when(repo.findByEntityIdIn(anyList())).thenReturn(List.of(
                entity(ENTITY_R_VOLT, "241.2", null),
                entity(ENTITY_GRID_VOLTAGE_MAX, "248.5", null),
                entity(ENTITY_GRID_VOLTAGE_MAX_TODAY, "254.1", null),
                entity(ENTITY_SHUTDOWN, "on", null),
                entity(ENTITY_SHUTDOWNS_TODAY, "2", null),
                entity(ENTITY_SHUTDOWNS_MONTH, "7", null),
                entity(ENTITY_SPECIFIC_YIELD_TODAY, "3.42", null),
                entity(ENTITY_EAST_SHARE, "61.5", null)));

        PvInverterDto dto = service.getPvData();

        assertEquals(new BigDecimal("248.5"), dto.getGridVoltageMax()); // encja HA ma pierwszeństwo przed wyliczeniem
        assertEquals(new BigDecimal("254.1"), dto.getGridVoltageMaxToday());
        assertTrue(dto.getShutdownActive());
        assertEquals(new BigDecimal("2"), dto.getShutdownsToday());
        assertEquals(new BigDecimal("7"), dto.getShutdownsMonth());
        assertEquals(new BigDecimal("3.42"), dto.getSpecificYieldToday());
        assertEquals(new BigDecimal("61.5"), dto.getEastSharePercent());
    }

    @Test
    void nightUnknownStatesBecomeNullNotZero() {
        when(repo.findByEntityIdIn(anyList())).thenReturn(List.of(
                entity(ENTITY_GENERATION_POWER, "unknown", null),
                entity(ENTITY_RUNNING_STATE, "unknown", null),
                entity(ENTITY_INVERTER, "off-line", null)));

        PvInverterDto dto = service.getPvData();

        assertNull(dto.getGenerationPower());
        assertNull(dto.getRunningState());
        assertNull(dto.getRunningStateLevel());
        assertFalse(dto.getInverterOnline());
        assertNull(dto.getGridVoltageMax());
        assertNull(dto.getDeviceType());
    }

    @Test
    void energyPrefersHaUtilityMeterAndFallsBackToFoxess() {
        when(repo.findByEntityIdIn(anyList())).thenReturn(List.of(
                entity(ENTITY_PV_ENERGY_TODAY, "12.4", null),          // noc: utility_meter trzyma wartość
                entity(ENTITY_ENERGY_GENERATED, "unknown", null),
                entity(ENTITY_PV_ENERGY_MONTH, "unknown", null),       // np. jeszcze zbiera dane
                entity(ENTITY_ENERGY_GENERATED_MONTH, "163.6", null)));

        PvInverterDto dto = service.getPvData();

        assertEquals(new BigDecimal("12.4"), dto.getEnergyGeneratedToday());
        assertEquals(new BigDecimal("163.6"), dto.getEnergyGeneratedMonth());
    }

    @Test
    void runningStateLevels() {
        assertEquals("fault", level("165: fault"));
        assertEquals("fault", level("166: permanent-fault"));
        assertEquals("idle", level("162: checking"));
        assertEquals("idle", level("164: off-grid"));
        assertEquals("warning", level("167: standby"));
        assertEquals("warning", level("garbage"));
    }

    private static String level(String state) {
        PvInverterDto dto = new PvInverterDto();
        PvInverterService.applyRunningState(dto, state);
        return dto.getRunningStateLevel();
    }

    @Test
    void unusualAttributesDoNotBreakSnapshot() {
        HaEntity inverter = entity(ENTITY_INVERTER, "on-line", null);
        // wpis historii jako obiekt (nie tekst), wartości: liczba, null, pusty tekst, obiekt
        inverter.setPayload("[{\"attributes\":{\"deviceType\":8,\"masterVersion\":null,\"managerVersion\":\" \",\"slaveVersion\":{\"a\":1}}}]");
        HaEntity update = entity(ENTITY_CLOUD_UPDATE, "on", null);
        update.setPayload("{zepsute");
        when(repo.findByEntityIdIn(anyList())).thenReturn(List.of(inverter, update));

        PvInverterDto dto = service.getPvData();

        assertEquals("8", dto.getDeviceType());
        assertNull(dto.getMasterVersion());
        assertNull(dto.getManagerVersion());
        assertNull(dto.getSlaveVersion());
        assertNull(dto.getLastCloudSync());
        assertTrue(dto.getInverterOnline());
        assertTrue(dto.getIntegrationUpdateAvailable());
        assertNull(dto.getIntegrationVersion());
    }
}
