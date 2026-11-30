package pl.kmalysiak.notificator.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import pl.kmalysiak.notificator.dto.HaEntityDto;
import pl.kmalysiak.notificator.model.NotificationData;
import pl.kmalysiak.notificator.model.entity.NotificationTemplateEntity;
import pl.kmalysiak.notificator.model.entity.DictionaryEntity;
import pl.kmalysiak.notificator.repo.DictionaryRepo;
import pl.kmalysiak.notificator.repo.NotificationTemplateRepo;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class NotificationMapperTest {


    private NotificationTemplateRepo templateRepository;
    private NotificationMapper notificationMapper;
    private NotificationTemplateEntity ent = new NotificationTemplateEntity();

    private final DictionaryRepo dictionaryRepo = Mockito.mock(DictionaryRepo.class);

    @BeforeEach
    public void suiteSetup() {
        templateRepository = Mockito.mock(NotificationTemplateRepo.class);
        this.notificationMapper = new NotificationMapper(templateRepository, dictionaryRepo);
        notificationMapper.configureFreemarker();

        ent.setId(1L);
        ent.setStatusTemplate(loadFile("binary_sensor.move_stairs_status.ftl"));


    }

    @Test
    public void shouldRenderTestWhenEntityStateAndIdIsKnown() {
        // Mock repository to return our test template
        when(templateRepository.findById(1L)).thenReturn(Optional.of(ent));
        HaEntityDto haEnt = new HaEntityDto();
        haEnt.setEntityId("weather.forecast_dom");
        haEnt.setCurrState("on");
        haEnt.setNotificationTemplateId(1L);
        haEnt.setCurrTimestamp(LocalDateTime.of(2022, 1, 1, 1, 2, 3, 400));
        NotificationData res = notificationMapper.getEntFriendlyNameAndMsgContentForNotification(haEnt);

//        assertEquals("pogoda", res.getFirst());
//        assertEquals("otwarty", res.getSecond());
    }

    @Test
    public void shouldRenderTestWhenEntityStateAndIdUnknown() {
        // Mock repository to return our test template
        when(templateRepository.findById(1L)).thenReturn(Optional.of(ent));
        HaEntityDto haEnt = new HaEntityDto();
        haEnt.setEntityId("unknown_id");
        haEnt.setCurrState("some_strange_state");
        haEnt.setNotificationTemplateId(1L);
        haEnt.setCurrTimestamp(LocalDateTime.of(2022, 1, 1, 1, 2, 3, 400));
        NotificationData res = notificationMapper.getEntFriendlyNameAndMsgContentForNotification(haEnt);

//        assertEquals("unknown_id", res.getFirst());
//        assertEquals("some_strange_state", res.getSecond());
    }


    private NotificationData notify(String ftl, String curr, String prev) {
        NotificationTemplateEntity t = new NotificationTemplateEntity();
        t.setStatusTemplate(loadFile(ftl).strip());
        when(templateRepository.findById(99L)).thenReturn(Optional.of(t));
        HaEntityDto e = new HaEntityDto();
        e.setEntityId("x");
        e.setCurrState(curr);
        e.setPrevState(prev);
        e.setNotificationTemplateId(99L);
        e.setCurrTimestamp(LocalDateTime.of(2026, 11, 30, 12, 0));
        return notificationMapper.getEntFriendlyNameAndMsgContentForNotification(e);
    }

    private void check(String ftl, String curr, String prev, String msg, String level) {
        NotificationData nd = notify(ftl, curr, prev);
        assertEquals(msg, nd.msg());
        assertEquals(level, nd.level());
    }

    @Test
    void pumpErrorIsAlarmWithDictionaryText() {
        DictionaryEntity d = new DictionaryEntity();
        d.setValue("Zabezpieczenie przepływu - POTWIERDZONE empirycznie");
        when(dictionaryRepo.findByDictNumAndCode(4, "8")).thenReturn(Optional.of(d));
        String f = "pompa_awaria.ftl";
        check(f, "8.0", "0.0", "kod 8: Zabezpieczenie przepływu", "error");
        check(f, "8.0", "unavailable", "kod 8: Zabezpieczenie przepływu", "error");
        check(f, "8.0", null, "kod 8: Zabezpieczenie przepływu", "error");
        check(f, "116.0", "8.0", "kod 116: nieznany kod", "error");
        for (String[] s : new String[][]{{"8.0", "8.0"}, {"0.0", "8.0"}, {"0.0", "unavailable"}, {"0.0", null},
                {"unavailable", "8.0"}, {"unknown", "0.0"}})
            check(f, s[0], s[1], "##no_notification##", "info");
    }

    @Test
    void inverterLevels() {
        String f = "20_falownik.ftl";
        check(f, "163: on-grid", "162: checking", "uruchomiony", "info");
        check(f, "164: off-grid", "163: on-grid", "wyłączony", "info");
        check(f, "165: fault", "163: on-grid", "błąd", "error");
        check(f, "166: permanent-fault", "165: fault", "błąd trwały", "error");
        check(f, "169: fct", "163: on-grid", "nieznany stan (169: fct)", "info");
        check(f, "unknown", "165: fault", "##no_notification##", "info");
    }

    @Test
    void backupLevels() {
        check("18_backup.ftl", "OK 2026", null, "OK", "info");
        check("18_backup.ftl", "BŁĄD 2026", null, "NOK", "error");
        check("18_backup.ftl", "ZALEGŁA", null, "zaległy", "info");
    }

    // szablony mogą trafić do bazy przed wdrożeniem: stary backend nie zna dict() ani level
    @Test
    void pumpTemplateRendersWithoutDict() throws Exception {
        var cfg = new freemarker.template.Configuration(freemarker.template.Configuration.VERSION_2_3_34);
        HaEntityDto e = new HaEntityDto();
        e.setCurrState("8.0");
        var out = new java.io.StringWriter();
        new freemarker.template.Template("t", loadFile("pompa_awaria.ftl").strip(), cfg).process(e, out);
        assertEquals("kod 8", out.toString());
    }

    @Test
    void parallelRendersDoNotMixTemplates() {
        java.util.stream.IntStream.range(0, 5000).parallel().forEach(i -> {
            String level = i % 2 == 0 ? "error" : "info";
            var r = notificationMapper.render("<#assign level='" + level + "'>" + i + "x", new HaEntityDto());
            assertEquals(i + "x", r.msg());
            assertEquals(level, r.level());
        });
    }

    @Test
    void unknownOrMissingLevelIsInfo() {
        assertEquals("info", new NotificationData("a", "b", "c", "1", null).level());
        assertEquals("info", new NotificationData("a", "b", "c", "1", "bzdura").level());
    }

    @Test
    void levelSurvivesLogAndReplay() {
        var logRepo = Mockito.mock(pl.kmalysiak.notificator.repo.NotificationLogRepo.class);
        var saved = new java.util.ArrayList<pl.kmalysiak.notificator.model.entity.NotificationLogEntity>();
        when(logRepo.save(Mockito.any())).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(logRepo.findByTimestampAfterOrderByTimestampAsc(Mockito.any())).thenReturn(saved);
        var svc = new NotificationLogService(logRepo);
        svc.addToLog(new NotificationData("a", "b", "c", "1796023499", "error"), "all");
        assertEquals("error", svc.getRecentSince(LocalDateTime.now()).get(0).level());
    }

    public String loadFile(String fname) {
        String path = "src/test/resources/templates/" + fname;
        File file = new File(path);
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}

