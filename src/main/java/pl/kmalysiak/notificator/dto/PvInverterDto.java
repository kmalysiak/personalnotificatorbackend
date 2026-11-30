package pl.kmalysiak.notificator.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Snapshot falownika PV FoxESS T8 (integracja chmurowa {@code macxq/foxess-ha}, bez baterii, bez licznika),
 * złożony z wierszy {@code ha_entity} (prefiks {@code sensor.foxess_}). Wybór pól wg specyfikacji
 * „Encje PV do dashboardu na komórkę” (2026-11-23) - sekcje 1 (ekran główny) i 2 (diagnostyka);
 * encje z sekcji 3 (bateria, licznik, PV3-6, moc „na fazę”) celowo pominięte.
 * <p>
 * Dane z chmury FoxESS: moc/napięcia co 5 min, liczniki energii co 15 min, opóźnienie ~20 min.
 * W nocy (falownik {@code off-line}) wszystkie pomiary są w HA {@code unknown} - tu mapowane na
 * {@code null} (nie 0): klient pokazuje „—” i przerwę na wykresie.
 */
@Data
public class PvInverterDto {

    /** moment złożenia snapshotu przez {@code PvInverterService#getPvData()} */
    private LocalDateTime timestamp;

    /**
     * najnowszy {@code curr_timestamp} spośród encji pomiarowych - „dane z godz.” (czas pobrania z chmury
     * przez HA, strefa Warszawa). Atrybut {@code lastCloudSync} falownika nie nadaje się, bo w bazie
     * aktualizuje się tylko przy zmianie on-line/off-line.
     */
    private LocalDateTime dataTimestamp;

    // ---- ekran główny ----

    /** sensor.foxess_generation_power - moc AC oddawana przez falownik, kW */
    private BigDecimal generationPower;

    /** sensor.foxess_pv1_power - moc DC stringu PV1 = zachód (15 modułów, 5,40 kWp), kW */
    private BigDecimal pv1Power;

    /** sensor.foxess_pv2_power - moc DC stringu PV2 = wschód (12 modułów, 4,32 kWp), kW */
    private BigDecimal pv2Power;

    /**
     * energia dziś, kWh - sensor.pv_energia_dzis (utility_meter w HA, zero o północy, w nocy trzyma wartość);
     * dopóki go brak / zbiera dane: sensor.foxess_energy_generated (w nocy unknown → null)
     */
    private BigDecimal energyGeneratedToday;

    /** energia w bieżącym miesiącu, kWh - sensor.pv_energia_miesiac, fallback sensor.foxess_energy_generated_month */
    private BigDecimal energyGeneratedMonth;

    /** sensor.foxess_running_state - surowy stan, np. {@code "163: on-grid"}; {@code unknown} → null */
    private String runningState;

    /** kod z {@link #runningState} (część przed {@code :}), np. 163 */
    private Integer runningStateCode;

    /** nazwa z {@link #runningState} (część po {@code :}), np. {@code "on-grid"} */
    private String runningStateName;

    /**
     * klasyfikacja stanu do koloru na komórce: {@code ok} (163), {@code idle} (160/161/162/164),
     * {@code warning} (167-170 i nieznane kody), {@code fault} (165/166); null gdy brak stanu
     */
    private String runningStateLevel;

    /** sensor.foxess_inverter - łączność z chmurą: on-line → true, off-line → false (w nocy normalne) */
    private Boolean inverterOnline;

    // ---- diagnostyka ----

    /** sensor.foxess_r_volt / s_volt / t_volt - napięcie sieci na fazach, V (≥ 253 V = wyłączenie) */
    private BigDecimal gridVoltageL1;
    private BigDecimal gridVoltageL2;
    private BigDecimal gridVoltageL3;

    /**
     * najwyższe z trzech napięć faz teraz, V - z encji {@code sensor.pv_napiecie_sieci_max}, a dopóki jej
     * nie ma w HA (lub jest unknown), liczone tu jako max z {@link #gridVoltageL1}..{@link #gridVoltageL3}
     */
    private BigDecimal gridVoltageMax;

    /** sensor.foxess_pv1_volt / pv2_volt - napięcie DC stringów, V */
    private BigDecimal pv1Voltage;
    private BigDecimal pv2Voltage;

    /** sensor.foxess_pv1_current / pv2_current - prąd DC stringów, A */
    private BigDecimal pv1Current;
    private BigDecimal pv2Current;

    /** sensor.foxess_pv_power - suma mocy DC (PV1+PV2), kW */
    private BigDecimal pvPower;

    /** sensor.foxess_inv_temperature - temperatura falownika, °C */
    private BigDecimal inverterTemperature;

    /** sensor.foxess_boost_temperature - temperatura stopnia DC/DC, °C */
    private BigDecimal boostTemperature;

    /** sensor.foxess_ambient_temperature - temperatura we wnętrzu obudowy (NIE pogodowa), °C */
    private BigDecimal enclosureTemperature;

    /** sensor.foxess_energy_generated_cumulative - licznik od uruchomienia, kWh */
    private BigDecimal energyGeneratedTotal;

    /** sensor.foxess_r_freq / s_freq / t_freq - częstotliwość sieci, Hz */
    private BigDecimal gridFrequencyL1;
    private BigDecimal gridFrequencyL2;
    private BigDecimal gridFrequencyL3;

    // ---- o instalacji (atrybuty, bez SN / nazwy instalacji) ----

    /** atrybut deviceType z sensor.foxess_inverter, np. {@code "T8"} */
    private String deviceType;

    /** atrybuty masterVersion / managerVersion / slaveVersion z sensor.foxess_inverter (firmware) */
    private String masterVersion;
    private String managerVersion;
    private String slaveVersion;

    /**
     * atrybut lastCloudSync z sensor.foxess_inverter (czas lokalny bez strefy). Uwaga: payload dopisuje się
     * tylko przy zmianie stanu encji, więc w praktyce to czas ostatniego przejścia on-line/off-line -
     * aktualność danych lepiej brać z {@link #dataTimestamp}
     */
    private LocalDateTime lastCloudSync;

    /** update.foxess_cloud_update: on → true (jest aktualizacja integracji), off → false */
    private Boolean integrationUpdateAvailable;

    /** atrybut installed_version z update.foxess_cloud_update, np. {@code "v0.61.1"} */
    private String integrationVersion;

    // ---- encje pochodne (sekcja 4 specyfikacji) - do utworzenia w HA; do tego czasu null ----

    /** sensor.pv_napiecie_sieci_max_dzis - najwyższe napięcie fazy dziś (statistics, od północy), V */
    private BigDecimal gridVoltageMaxToday;

    /**
     * binary_sensor.pv_wylaczenie - wyłączenie w dzień (falownik on-line, słońce nad horyzontem,
     * generation_power &lt; 0,05 kW, a 5 min wcześniej &gt; 1 kW)
     */
    private Boolean shutdownActive;

    /** sensor.pv_wylaczenia_dzis - liczba wyłączeń dziś */
    private BigDecimal shutdownsToday;

    /** sensor.pv_wylaczenia_miesiac - liczba wyłączeń w bieżącym miesiącu */
    private BigDecimal shutdownsMonth;

    /** sensor.pv_uzysk_dzis_kwh_kwp - uzysk dzienny na kWp (energy_generated / 9,72), kWh/kWp */
    private BigDecimal specificYieldToday;

    /** sensor.pv_wschod_zachod - udział wschodu (PV2) w bieżącej mocy, % */
    private BigDecimal eastSharePercent;
}
