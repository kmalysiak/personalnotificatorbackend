# Zakładka PV w aplikacji mobilnej — kontrakt WS `pv_snapshot`

Ekstrakt dla sesji rozwijającej aplikację na Androida. Stan na **2026-11-23**. Backend: `notificator-backend`
(Spring Boot), źródło prawdy: `dto/PvInverterDto.java` + `service/PvInverterService.java`.
Instalacja: falownik FoxESS T8 (8 kW), bez baterii, bez licznika. Dwa stringi: **PV1 = zachód**
(15 modułów, 5,40 kWp), **PV2 = wschód** (12 modułów, 4,32 kWp), razem 9,72 kWp.

## Cel

Nowa, osobna zakładka „PV” w aplikacji, zasilana wiadomością WS `pv_snapshot`. Wiadomość jest niezależna
od `haier_snapshot` (pompa ciepła) i od zwykłych powiadomień.

## Transport

- To samo połączenie WS co dotąd: `/ws/notifications`, ten sam handshake (`Authorization: Bearer
  <Firebase ID token>`, `X-FCM-Token`). Nic nowego do subskrybowania — backend wysyła snapshot sam.
- Broadcast do **wszystkich** żywych sesji co **15 s** (konfigurowalne po stronie serwera, `WS_PV_BS_INT`).
  Po połączeniu pierwszy snapshot przychodzi najpóźniej po ~15 s.
- Każdy snapshot to **pełny stan** (nie delta) — po prostu zastępuj poprzedni.
- **Nie** jest retransmitowany po reconnekcie (to nie powiadomienie) i nie idzie przez FCM.

## Rozpoznawanie wiadomości

Na tym samym WS przychodzą dwa kształty:

| Kształt | Rozpoznanie | Przykłady |
|---|---|---|
| płaski `NotificationData` (mapa string→string) | ma pole `type` | `ws_ping`, powiadomienia z HA |
| koperta `{ "msgType": "...", "payload": {...} }` | ma pole `msgType` | `haier_snapshot`, **`pv_snapshot`** |

Nieznany `msgType` → ignorować (w przyszłości mogą dojść kolejne).

**Ważne — snapshot to NIE jest powiadomienie.** Koperty z `msgType` (`haier_snapshot`, `pv_snapshot`) to
dane do ekranów: nie wolno ich pokazywać jako powiadomienia, wrzucać do listy/historii powiadomień, dedupować
jak powiadomień ani liczyć do `lastSeen`. Powiadomieniem jest wyłącznie płaski `NotificationData` z `type`
różnym od `ws_ping`. Backend trzyma te tory osobno (snapshoty nie trafiają do logu powiadomień, nie są
retransmitowane, nie idą przez FCM). Objaw błędu po stronie apki (zgłoszony 2026-11-23): co 15 s
powiadomienie „websocket” z godziną = apka nie rozpoznaje `pv_snapshot` i traktuje kopertę jak
`NotificationData` (brak `entityFriendlyName`/`msg`). Rozpoznawanie musi iść po obecności `msgType`,
nie po liście znanych typów — wtedy każdy przyszły snapshot też będzie bezpieczny.

## Format

```json
{
  "msgType": "pv_snapshot",
  "payload": { ...pola niżej... }
}
```

Serializacja: liczby to prawdziwe liczby JSON (`BigDecimal`, mogą mieć różną liczbę miejsc po przecinku,
np. `0.692`, `243.0`, `0.2773`), booleany to booleany, daty to `"YYYY-MM-DDTHH:mm:ss[.ffffff]"` **bez strefy,
czas lokalny Europe/Warsaw**. Pola bez wartości przychodzą jako `null` (pole jest obecne w JSON).

## Kluczowa zasada: `null` ≠ 0

- **Noc:** ok. 15–30 min po zachodzie falownik przechodzi w off-line i **wszystkie pomiary są `null`**
  (rano wracają). Pokazuj „—” albo „noc / falownik wyłączony”.
- `inverterOnline == false` = falownik wyłączony na noc (normalne, nie błąd).
- Pola z sekcji „encje pochodne” są dziś **zawsze `null`** — encje jeszcze nie istnieją w HA. Ukrywaj
  kafelki z `null` zamiast pokazywać „—” na stałe; wypełnią się same, bez zmiany kontraktu.

## Świeżość danych

- Dane pochodzą z chmury FoxESS: moc i napięcia zmieniają się **co 5 min**, energia **co 15 min**,
  z opóźnieniem **~20 min** względem rzeczywistości. Snapshot co 15 s to tylko powtarzanie tego samego.
- Do „dane z godz. HH:mm” używaj **`dataTimestamp`**. Nie używaj `lastCloudSync` (to czas ostatniego
  przejścia on-line/off-line, zwykle rano).
- Animacje „live” nie mają sensu — dane są skokowe.

## Pola `payload`

### Meta

| Pole | Typ | Opis |
|---|---|---|
| `timestamp` | datetime | Kiedy serwer złożył snapshot (prawie „teraz”) |
| `dataTimestamp` | datetime \| null | Najnowszy odczyt pomiaru z chmury — „dane z godz.” |

### Ekran główny

| Pole | Typ | Jedn. | Zakres / uwagi |
|---|---|---|---|
| `generationPower` | number \| null | kW | Moc AC „ile teraz produkuję”. 0 … ~8 (realnie maks. ~7,5). **Główna liczba ekranu** |
| `pv1Power` | number \| null | kW | String **zachód**, 0 … ~5. Rano mało, po południu dużo |
| `pv2Power` | number \| null | kW | String **wschód**, 0 … ~4. Rano dużo, po południu mało |
| `energyGeneratedToday` | number \| null | kWh | Dziś, 0 … ~65, zero o północy. Z licznika `sensor.pv_energia_dzis` w HA — **w nocy trzyma wartość z wieczora**, nie `null` |
| `energyGeneratedMonth` | number \| null | kWh | Bieżący miesiąc, 0 … ~1400, zero 1. dnia. Z `sensor.pv_energia_miesiac` w HA, w nocy jw. |
| `runningState` | string \| null | — | Surowy stan, np. `"163: on-grid"` |
| `runningStateCode` | int \| null | — | Kod, np. `163` |
| `runningStateName` | string \| null | — | Nazwa, np. `"on-grid"` |
| `runningStateLevel` | string \| null | — | `ok` / `idle` / `warning` / `fault` — gotowa klasyfikacja do koloru (tabela niżej) |
| `inverterOnline` | bool \| null | — | Łączność falownika z chmurą; `false` w nocy = normalne |

**Stany falownika** (kolor bierz z `runningStateLevel`, tekst możesz przetłumaczyć po `runningStateCode`):

| Kod | Nazwa | `runningStateLevel` | Kolor | Proponowany tekst PL |
|---|---|---|---|---|
| 163 | on-grid | `ok` | zielony | praca |
| 162 | checking | `idle` | szary | sprawdzanie sieci (rano ~10–40 min) |
| 164 | off-grid | `idle` | szary | wyłączony (brak słońca) |
| 160 | self-test | `idle` | szary | autotest |
| 161 | waiting | `idle` | szary | oczekiwanie |
| 165 | fault | `fault` | czerwony | awaria |
| 166 | permanent-fault | `fault` | czerwony | awaria trwała — serwis |
| 167–170 i inne | standby / upgrading / fct / illegal / nieznany | `warning` | żółty | nazwa z `runningStateName` |
| — | (`null`) | `null` | — | „—” |

Powiadomienia o zmianach stanu falownika (`uruchomiony` / `wyłączony` / `błąd`) już przychodzą osobno jako
zwykłe powiadomienia z `type = "falownik"` — zakładka PV nie musi ich generować.

### Diagnostyka (drugi ekran / szczegóły)

| Pole | Typ | Jedn. | Zakres / progi |
|---|---|---|---|
| `gridVoltageL1`, `gridVoltageL2`, `gridVoltageL3` | number \| null | V | Norma 207–253, typowo 228–250 |
| `gridVoltageMax` | number \| null | V | Najwyższa z faz — **to pokazuj na ekranie**. **≥ 250 żółty, ≥ 253 czerwony** (przy ≥ 253 V falownik się wyłącza). Maks. w 2026: 261 V |
| `pv1Voltage` (zachód), `pv2Voltage` (wschód) | number \| null | V | W pracy PV1 ~450–560, PV2 ~360–450 |
| `pv1Current`, `pv2Current` | number \| null | A | 0 … ~11 |
| `pvPower` | number \| null | kW | Suma DC. `generationPower / pvPower` ≈ 0,96–0,97 = sprawność falownika |
| `inverterTemperature` | number \| null | °C | Ostrzeżenie **> 60 °C** |
| `boostTemperature` | number \| null | °C | ~0 … 70 |
| `enclosureTemperature` | number \| null | °C | Wnętrze obudowy — **nie** pokazywać jako temperatury pogodowej |
| `energyGeneratedTotal` | number \| null | kWh | Licznik od uruchomienia (~37 182 na 23.11.2026) — ekran „o instalacji” |
| `gridFrequencyL1..L3` | number \| null | Hz | 49,8 … 50,2, zwykle 49,99–50,01. Opcjonalne |

Zdrowe moduły: napięcie na moduł podobne w obu stringach (`pv1Voltage / 15 ≈ pv2Voltage / 12 ≈ ~31 V`).

### O instalacji

| Pole | Typ | Uwagi |
|---|---|---|
| `deviceType` | string \| null | np. `"T8"` |
| `masterVersion`, `managerVersion`, `slaveVersion` | string \| null | Wersje firmware |
| `lastCloudSync` | datetime \| null | Czas ostatniego przejścia on-line/off-line — **nie** do „dane z godz.” |
| `integrationVersion` | string \| null | Wersja integracji HA, np. `"v0.61.1"` — dla admina |
| `integrationUpdateAvailable` | bool \| null | `true` = jest aktualizacja integracji — dla admina |

Numery seryjne i nazwa instalacji celowo nie są wysyłane.

### Encje pochodne — dziś zawsze `null`

Będą wypełnione, gdy powstaną odpowiednie encje w HA. Projektuj UI tak, żeby kafelek pojawił się sam,
gdy wartość przestanie być `null`.

| Pole | Typ | Jedn. | Opis |
|---|---|---|---|
| `gridVoltageMaxToday` | number \| null | V | Najwyższe napięcie fazy dziś (od północy). Te same progi co `gridVoltageMax` |
| `shutdownActive` | bool \| null | — | Wyłączenie w dzień (np. przez przepięcie sieci). `true` → czerwony baner |
| `shutdownsToday` | number \| null | szt. | Liczba wyłączeń dziś |
| `shutdownsMonth` | number \| null | szt. | Liczba wyłączeń w miesiącu |
| `specificYieldToday` | number \| null | kWh/kWp | Uzysk dzienny na kWp |
| `eastSharePercent` | number \| null | % | Udział wschodu (PV2) w bieżącej mocy |

Do czasu ich powstania app może sama policzyć: udział wschodu = `pv2Power / (pv1Power + pv2Power)`,
uzysk = `energyGeneratedToday / 9.72`. Wyłączenia przez przepięcie (≥ 253 V) trwają zwykle krócej niż
5 min, więc rzadko widać je jako `165: fault`.

## Przykład — dzień (realne dane z 2026-11-23, pochmurno)

```json
{
  "msgType": "pv_snapshot",
  "payload": {
    "timestamp": "2026-11-23T12:10:03.512",
    "dataTimestamp": "2026-11-23T12:08:28.48992",
    "generationPower": 0.692,
    "pv1Power": 0.2773,
    "pv2Power": 0.4494,
    "energyGeneratedToday": 0.6,
    "energyGeneratedMonth": 163.0,
    "runningState": "163: on-grid",
    "runningStateCode": 163,
    "runningStateName": "on-grid",
    "runningStateLevel": "ok",
    "inverterOnline": true,
    "gridVoltageL1": 241.2,
    "gridVoltageL2": 243.0,
    "gridVoltageL3": 244.0,
    "gridVoltageMax": 244.0,
    "pv1Voltage": 554.6,
    "pv2Voltage": 449.4,
    "pv1Current": 0.5,
    "pv2Current": 1.0,
    "pvPower": 0.7267,
    "inverterTemperature": 24.0,
    "boostTemperature": 24.0,
    "enclosureTemperature": 32.0,
    "energyGeneratedTotal": 37182.1,
    "gridFrequencyL1": 50.01,
    "gridFrequencyL2": 50.01,
    "gridFrequencyL3": 50.01,
    "deviceType": "T8",
    "masterVersion": "3.34",
    "managerVersion": "3.09",
    "slaveVersion": "3.01",
    "lastCloudSync": "2026-11-23T07:37:45.478773",
    "integrationUpdateAvailable": false,
    "integrationVersion": "v0.61.1",
    "gridVoltageMaxToday": null,
    "shutdownActive": null,
    "shutdownsToday": null,
    "shutdownsMonth": null,
    "specificYieldToday": null,
    "eastSharePercent": null
  }
}
```

## Przykład — noc

```json
{
  "msgType": "pv_snapshot",
  "payload": {
    "timestamp": "2026-11-23T22:00:00.104",
    "dataTimestamp": "2026-11-23T16:01:12.33",
    "generationPower": null, "pv1Power": null, "pv2Power": null,
    "energyGeneratedToday": 4.8, "energyGeneratedMonth": 167.2,
    "runningState": "164: off-grid", "runningStateCode": 164, "runningStateName": "off-grid",
    "runningStateLevel": "idle",
    "inverterOnline": false,
    "gridVoltageL1": null, "gridVoltageL2": null, "gridVoltageL3": null, "gridVoltageMax": null,
    "...": "pozostałe pomiary null; pola „o instalacji” zostają wypełnione"
  }
}
```

(`runningState` w nocy bywa też `null`, np. po restarcie HA. Energia dziś/miesiąc w nocy **nie** jest
`null` — liczniki w HA trzymają wartość z wieczora.)

## Proponowany układ zakładki (do decyzji w sesji apki)

1. **Nagłówek:** `generationPower` duża liczba + kolorowy znacznik stanu (`runningStateLevel`) + „dane z HH:mm”.
   W nocy: „noc — falownik wyłączony”.
2. **Wschód / zachód:** dwa paski `pv2Power` (wschód) i `pv1Power` (zachód).
3. **Energia:** dziś / miesiąc (+ uzysk kWh/kWp).
4. **Sieć:** `gridVoltageMax` z kolorem progu (+ max dziś, liczba wyłączeń — gdy przestaną być `null`).
5. **Szczegóły (rozwijane):** napięcia/prądy stringów, temperatury, częstotliwości, „o instalacji”.

## Obliczenia po stronie apki (uzgodnione 2026-11-23)

OK, zostają w apce, liczone z bieżącego snapshotu (bez pamięci): udział wschodu
`pv2Power / (pv1Power + pv2Power)` dopóki `eastSharePercent == null`, uzysk `energyGeneratedToday / 9.72`
dopóki `specificYieldToday == null`, sprawność `generationPower / pvPower`, napięcie na moduł
`pv1Voltage / 15` i `pv2Voltage / 12`. Gdy pole z backendu przestanie być `null` — ma pierwszeństwo.
Uzysk działa też wieczorem, bo `energyGeneratedToday` nie jest już wtedy `null`.

## Czego backend (jeszcze) nie robi

- **Wykresy / historia — poza zakresem (decyzja 2026-11-23).** Zakładka PV pokazuje wyłącznie wartości
  „teraz” + encje pochodne z HA. Nie będzie pola `todayPowerSeries` ani endpointu historii; apka nie
  zbiera też historii sama ze snapshotów.
- Brak danych lokalnych (Modbus) i czujnika nasłonecznienia — przyszłe źródła, dojdą jako nowe pola.
