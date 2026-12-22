package pl.kmalysiak.notificator.service;

import tools.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import pl.kmalysiak.notificator.dto.PvInverterDto;
import pl.kmalysiak.notificator.model.entity.HaEntity;
import pl.kmalysiak.notificator.repo.HaEntityRepo;
import pl.kmalysiak.notificator.utils.CustomObjectMapper;
import pl.kmalysiak.notificator.utils.TimeZoneUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Czyta encje falownika FoxESS z {@code ha_entity} i składa je w jeden {@link PvInverterDto}
 * (wzorowane na {@link HaierHeatPumpService}).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PvInverterService {

    static final String ENTITY_GENERATION_POWER = "sensor.foxess_generation_power";
    static final String ENTITY_PV1_POWER = "sensor.foxess_pv1_power";
    static final String ENTITY_PV2_POWER = "sensor.foxess_pv2_power";
    static final String ENTITY_ENERGY_GENERATED = "sensor.foxess_energy_generated";
    static final String ENTITY_ENERGY_GENERATED_MONTH = "sensor.foxess_energy_generated_month";
    static final String ENTITY_RUNNING_STATE = "sensor.foxess_running_state";
    static final String ENTITY_INVERTER = "sensor.foxess_inverter";
    static final String ENTITY_R_VOLT = "sensor.foxess_r_volt";
    static final String ENTITY_S_VOLT = "sensor.foxess_s_volt";
    static final String ENTITY_T_VOLT = "sensor.foxess_t_volt";
    static final String ENTITY_PV1_VOLT = "sensor.foxess_pv1_volt";
    static final String ENTITY_PV2_VOLT = "sensor.foxess_pv2_volt";
    static final String ENTITY_PV1_CURRENT = "sensor.foxess_pv1_current";
    static final String ENTITY_PV2_CURRENT = "sensor.foxess_pv2_current";
    static final String ENTITY_PV_POWER = "sensor.foxess_pv_power";
    static final String ENTITY_INV_TEMPERATURE = "sensor.foxess_inv_temperature";
    static final String ENTITY_BOOST_TEMPERATURE = "sensor.foxess_boost_temperature";
    static final String ENTITY_AMBIENT_TEMPERATURE = "sensor.foxess_ambient_temperature";
    static final String ENTITY_ENERGY_GENERATED_CUMULATIVE = "sensor.foxess_energy_generated_cumulative";
    static final String ENTITY_R_FREQ = "sensor.foxess_r_freq";
    static final String ENTITY_S_FREQ = "sensor.foxess_s_freq";
    static final String ENTITY_T_FREQ = "sensor.foxess_t_freq";
    static final String ENTITY_CLOUD_UPDATE = "update.foxess_cloud_update";
    // encje pochodne (sekcja 4 specyfikacji) - jeszcze nie istnieją w HA, do tego czasu pola zostają null
    static final String ENTITY_GRID_VOLTAGE_MAX = "sensor.pv_napiecie_sieci_max";
    static final String ENTITY_GRID_VOLTAGE_MAX_TODAY = "sensor.pv_napiecie_sieci_max_dzis";
    static final String ENTITY_SHUTDOWN = "binary_sensor.pv_wylaczenie";
    static final String ENTITY_SHUTDOWNS_TODAY = "sensor.pv_wylaczenia_dzis";
    static final String ENTITY_SHUTDOWNS_MONTH = "sensor.pv_wylaczenia_miesiac";
    static final String ENTITY_SPECIFIC_YIELD_TODAY = "sensor.pv_uzysk_dzis_kwh_kwp";
    static final String ENTITY_EAST_SHARE = "sensor.pv_wschod_zachod";
    // utility_meter na sensor.foxess_energy_generated_cumulative (dzień / miesiąc) - w nocy trzyma wartość
    static final String ENTITY_PV_ENERGY_TODAY = "sensor.pv_energia_dzis";
    static final String ENTITY_PV_ENERGY_MONTH = "sensor.pv_energia_miesiac";

    /** encje pomiarowe z chmury - z nich liczony {@link PvInverterDto#getDataTimestamp()} */
    private static final List<String> MEASUREMENT_ENTITY_IDS = List.of(
            ENTITY_GENERATION_POWER, ENTITY_PV1_POWER, ENTITY_PV2_POWER,
            ENTITY_ENERGY_GENERATED, ENTITY_ENERGY_GENERATED_MONTH,
            ENTITY_R_VOLT, ENTITY_S_VOLT, ENTITY_T_VOLT,
            ENTITY_PV1_VOLT, ENTITY_PV2_VOLT, ENTITY_PV1_CURRENT, ENTITY_PV2_CURRENT, ENTITY_PV_POWER,
            ENTITY_INV_TEMPERATURE, ENTITY_BOOST_TEMPERATURE, ENTITY_AMBIENT_TEMPERATURE,
            ENTITY_ENERGY_GENERATED_CUMULATIVE,
            ENTITY_R_FREQ, ENTITY_S_FREQ, ENTITY_T_FREQ
    );

    private static final List<String> MONITORED_ENTITY_IDS = Stream.concat(
            MEASUREMENT_ENTITY_IDS.stream(),
            Stream.of(ENTITY_RUNNING_STATE, ENTITY_INVERTER, ENTITY_CLOUD_UPDATE,
                    ENTITY_GRID_VOLTAGE_MAX, ENTITY_GRID_VOLTAGE_MAX_TODAY, ENTITY_SHUTDOWN,
                    ENTITY_SHUTDOWNS_TODAY, ENTITY_SHUTDOWNS_MONTH, ENTITY_SPECIFIC_YIELD_TODAY, ENTITY_EAST_SHARE,
                    ENTITY_PV_ENERGY_TODAY, ENTITY_PV_ENERGY_MONTH)
    ).toList();

    /** stany HA oznaczające brak wartości (noc, restart HA) → null */
    private static final Set<String> UNAVAILABLE_STATES = Set.of("unavailable", "unknown");

    private final HaEntityRepo repo;

    public PvInverterDto getPvData() {
        Map<String, HaEntity> byId = repo.findByEntityIdIn(MONITORED_ENTITY_IDS).stream()
                .collect(Collectors.toMap(HaEntity::getEntityId, Function.identity(), (a, b) -> a));

        PvInverterDto dto = new PvInverterDto();
        dto.setTimestamp(TimeZoneUtils.getLocalDateTimeNow());
        dto.setDataTimestamp(MEASUREMENT_ENTITY_IDS.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .map(HaEntity::getCurrTimestamp)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null));

        dto.setGenerationPower(toBigDecimal(byId.get(ENTITY_GENERATION_POWER)));
        dto.setPv1Power(toBigDecimal(byId.get(ENTITY_PV1_POWER)));
        dto.setPv2Power(toBigDecimal(byId.get(ENTITY_PV2_POWER)));
        // utility_meter w HA trzyma wartość także w nocy; dopóki go brak (albo zbiera dane) - licznik FoxESS
        dto.setEnergyGeneratedToday(firstNonNull(toBigDecimal(byId.get(ENTITY_PV_ENERGY_TODAY)),
                toBigDecimal(byId.get(ENTITY_ENERGY_GENERATED))));
        dto.setEnergyGeneratedMonth(firstNonNull(toBigDecimal(byId.get(ENTITY_PV_ENERGY_MONTH)),
                toBigDecimal(byId.get(ENTITY_ENERGY_GENERATED_MONTH))));

        String runningState = toText(byId.get(ENTITY_RUNNING_STATE));
        dto.setRunningState(runningState);
        applyRunningState(dto, runningState);

        dto.setInverterOnline(toOnOff(byId.get(ENTITY_INVERTER), "on-line", "off-line"));

        dto.setGridVoltageL1(toBigDecimal(byId.get(ENTITY_R_VOLT)));
        dto.setGridVoltageL2(toBigDecimal(byId.get(ENTITY_S_VOLT)));
        dto.setGridVoltageL3(toBigDecimal(byId.get(ENTITY_T_VOLT)));
        BigDecimal gridVoltageMax = toBigDecimal(byId.get(ENTITY_GRID_VOLTAGE_MAX));
        dto.setGridVoltageMax(gridVoltageMax != null ? gridVoltageMax
                : Stream.of(dto.getGridVoltageL1(), dto.getGridVoltageL2(), dto.getGridVoltageL3())
                .filter(Objects::nonNull)
                .max(BigDecimal::compareTo)
                .orElse(null));

        dto.setPv1Voltage(toBigDecimal(byId.get(ENTITY_PV1_VOLT)));
        dto.setPv2Voltage(toBigDecimal(byId.get(ENTITY_PV2_VOLT)));
        dto.setPv1Current(toBigDecimal(byId.get(ENTITY_PV1_CURRENT)));
        dto.setPv2Current(toBigDecimal(byId.get(ENTITY_PV2_CURRENT)));
        dto.setPvPower(toBigDecimal(byId.get(ENTITY_PV_POWER)));
        dto.setInverterTemperature(toBigDecimal(byId.get(ENTITY_INV_TEMPERATURE)));
        dto.setBoostTemperature(toBigDecimal(byId.get(ENTITY_BOOST_TEMPERATURE)));
        dto.setEnclosureTemperature(toBigDecimal(byId.get(ENTITY_AMBIENT_TEMPERATURE)));
        dto.setEnergyGeneratedTotal(toBigDecimal(byId.get(ENTITY_ENERGY_GENERATED_CUMULATIVE)));
        dto.setGridFrequencyL1(toBigDecimal(byId.get(ENTITY_R_FREQ)));
        dto.setGridFrequencyL2(toBigDecimal(byId.get(ENTITY_S_FREQ)));
        dto.setGridFrequencyL3(toBigDecimal(byId.get(ENTITY_T_FREQ)));

        JsonNode inverterAttrs = latestAttributes(byId.get(ENTITY_INVERTER));
        dto.setDeviceType(attrText(inverterAttrs, "deviceType"));
        dto.setMasterVersion(attrText(inverterAttrs, "masterVersion"));
        dto.setManagerVersion(attrText(inverterAttrs, "managerVersion"));
        dto.setSlaveVersion(attrText(inverterAttrs, "slaveVersion"));
        dto.setLastCloudSync(toLocalDateTime(attrText(inverterAttrs, "lastCloudSync")));

        HaEntity cloudUpdate = byId.get(ENTITY_CLOUD_UPDATE);
        dto.setIntegrationUpdateAvailable(toOnOff(cloudUpdate, "on", "off"));
        dto.setIntegrationVersion(attrText(latestAttributes(cloudUpdate), "installed_version"));

        dto.setGridVoltageMaxToday(toBigDecimal(byId.get(ENTITY_GRID_VOLTAGE_MAX_TODAY)));
        dto.setShutdownActive(toOnOff(byId.get(ENTITY_SHUTDOWN), "on", "off"));
        dto.setShutdownsToday(toBigDecimal(byId.get(ENTITY_SHUTDOWNS_TODAY)));
        dto.setShutdownsMonth(toBigDecimal(byId.get(ENTITY_SHUTDOWNS_MONTH)));
        dto.setSpecificYieldToday(toBigDecimal(byId.get(ENTITY_SPECIFIC_YIELD_TODAY)));
        dto.setEastSharePercent(toBigDecimal(byId.get(ENTITY_EAST_SHARE)));

        return dto;
    }

    /** {@code "163: on-grid"} → kod 163, nazwa {@code on-grid}, poziom {@code ok} */
    static void applyRunningState(PvInverterDto dto, String runningState) {
        if (runningState == null) return;
        int sep = runningState.indexOf(':');
        String codePart = (sep >= 0 ? runningState.substring(0, sep) : runningState).trim();
        String namePart = sep >= 0 ? runningState.substring(sep + 1).trim() : null;
        dto.setRunningStateName(namePart == null || namePart.isEmpty() ? null : namePart);

        Integer code;
        try {
            code = Integer.valueOf(codePart);
        } catch (NumberFormatException e) {
            log.warn("Nieoczekiwany format sensor.foxess_running_state: '{}'", runningState);
            dto.setRunningStateLevel("warning");
            return;
        }
        dto.setRunningStateCode(code);
        dto.setRunningStateLevel(switch (code) {
            case 163 -> "ok";
            case 160, 161, 162, 164 -> "idle";
            case 165, 166 -> "fault";
            default -> "warning";
        });
    }

    /**
     * Atrybuty z najnowszego wpisu historii {@code payload} (tablica JSON stringów z eventami HA, najnowszy
     * na końcu). Uwaga: payload dopisuje się tylko przy evencie z HA, czyli przy zmianie stanu encji.
     */
    static JsonNode latestAttributes(HaEntity entity) {
        if (entity == null || entity.getPayload() == null || entity.getPayload().isBlank()) return null;
        try {
            JsonNode history = CustomObjectMapper.readTree(entity.getPayload());
            if (!history.isArray() || history.isEmpty()) return null;
            JsonNode last = history.get(history.size() - 1);
            JsonNode event = last.isString() ? CustomObjectMapper.readTree(last.asString()) : last;
            JsonNode attrs = event.get("attributes");
            return attrs == null || attrs.isNull() ? null : attrs;
        } catch (Exception e) {
            log.warn("Nie udało się odczytać atrybutów z payload encji:{}", entity.getEntityId(), e);
            return null;
        }
    }

    private static String attrText(JsonNode attrs, String name) {
        if (attrs == null) return null;
        JsonNode node = attrs.get(name);
        if (node == null || node.isNull()) return null;
        // wartość domyślna, bo asString() na obiekcie/tablicy rzuca wyjątek, a snapshot ma wyjść mimo to
        String text = node.asString("");
        return text.isBlank() ? null : text;
    }

    private static BigDecimal firstNonNull(BigDecimal a, BigDecimal b) {
        return a != null ? a : b;
    }

    /** np. {@code 2026-11-23T12:07:24.95} (czas lokalny bez strefy) */
    private static LocalDateTime toLocalDateTime(String value) {
        if (value == null) return null;
        try {
            return LocalDateTime.parse(value);
        } catch (Exception e) {
            log.warn("Nie udało się sparsować lastCloudSync '{}'", value);
            return null;
        }
    }

    private static String toText(HaEntity entity) {
        if (entity == null || entity.getCurrState() == null || entity.getCurrState().isBlank()) return null;
        String value = entity.getCurrState().trim();
        return UNAVAILABLE_STATES.contains(value.toLowerCase()) ? null : value;
    }

    private static Boolean toOnOff(HaEntity entity, String trueValue, String falseValue) {
        String value = toText(entity);
        if (value == null) return null;
        if (value.equalsIgnoreCase(trueValue)) return true;
        if (value.equalsIgnoreCase(falseValue)) return false;
        return null;
    }

    static BigDecimal toBigDecimal(HaEntity entity) {
        String value = toText(entity);
        if (value == null) return null;
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            log.warn("Nie udało się sparsować wartości liczbowej '{}' dla encji:{}", value, entity.getEntityId());
            return null;
        }
    }
}
