# Poziom ważności powiadomień (`level`) — kontrakt dla aplikacji

> Zastąpione przez `android_notifications_contract.md` — tam jest aktualna wersja.

Stan: 2026-11-30. Powiadomienie WS (płaski `NotificationData`) ma nowe pole tekstowe `level`, także w retransmisji
po reconnekcie:

```json
{"entityFriendlyName":"falownik","type":"falownik","msg":"błąd","timestamp":"1796023499","level":"error"}
```

| `level` | Znaczenie |
|---|---|
| `info` | normalna praca (domyślne; też gdy szablon nie ustawia poziomu i dla wpisów logu sprzed wdrożenia) |
| `error` | awaria — kandydat do budzika |

Brak pola (starszy backend) lub nieznana wartość → traktować jak `info`.

## Co wysyła jaki poziom

| `type` | `error` | `info` |
|---|---|---|
| `pompa awaria` (nowy) | `kod N: opis` przy każdym kodzie ≠ 0 | — |
| `falownik` | `błąd`, `błąd trwały` | `uruchomiony`, `wyłączony`, `nieznany stan (…)` |
| `kopia zapasowa` | `NOK` | `OK`, `zaległy` |
| pozostałe | — | wszystko, także `unavailable` |

`pompa awaria`: powrót kodu do 0 oraz `unavailable` nie wysyłają nic. Błąd trwający w czasie zaniku łączności
sniffera zgłosi się po powrocie ponownie (świadomie: lepiej dwa razy niż wcale).

## Do zrobienia w aplikacji
,
1. Nie parsować `msg` — decyduje wyłącznie `level`.
2. Przy typie zamiast przełącznika alarmu: **wyłączony / tylko awarie (`level == "error"`) / wszystko**.
   Migracja: `alarmEnabled=false` → wyłączony, `true` → wszystko (zachowuje dzisiejsze działanie).
3. **Bez limitu wieku** (decyzja użytkownika): zaległe powiadomienie z retransmisji uruchamia budzik tak samo jak
   bieżące. Duble odsiewa deduplikacja.
4. `level` nie wchodzi do klucza deduplikacji (powiadomienie może przyjść raz z polem, raz bez).
5. Nowy typ zostaje z alarmem **wyłączonym**, bez wyjątków dla `level` (decyzja użytkownika). Pełna lista typów
   przychodzi w `type_catalog` (`type_catalog_contract.md`), więc użytkownik włącza budzik ręcznie, zanim typ
   cokolwiek wyśle.
