package pl.kmalysiak.notificator.service;

import freemarker.core.Environment;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateExceptionHandler;
import freemarker.template.TemplateMethodModelEx;
import freemarker.template.TemplateModelException;
import freemarker.template.TemplateScalarModel;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import pl.kmalysiak.notificator.dto.HaEntityDto;
import pl.kmalysiak.notificator.model.NotificationData;
import pl.kmalysiak.notificator.model.entity.DictionaryEntity;
import pl.kmalysiak.notificator.model.entity.NotificationTemplateEntity;
import pl.kmalysiak.notificator.repo.DictionaryRepo;
import pl.kmalysiak.notificator.repo.NotificationTemplateRepo;
import pl.kmalysiak.notificator.utils.TimeZoneUtils;

import jakarta.annotation.PostConstruct;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class NotificationMapper {
    public static final String TEMPLATE_NAME = "dynamic";
    private final NotificationTemplateRepo repo;
    private final DictionaryRepo dictionaryRepo;
    Configuration cfg = new Configuration(Configuration.VERSION_2_3_34);

    @PostConstruct
    public void configureFreemarker() {
        cfg.setDefaultEncoding("UTF-8");
        cfg.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        cfg.setLogTemplateExceptions(false);
        cfg.setWrapUncheckedExceptions(true);
        cfg.setSharedVariable("dict", (TemplateMethodModelEx) this::dict);
    }

    public NotificationData getEntFriendlyNameAndMsgContentForNotification(HaEntityDto dto) {

        String statusTempl = Optional
                .ofNullable(dto.getNotificationTemplateId())
                .flatMap(repo::findById)
                .map(NotificationTemplateEntity::getStatusTemplate)
                .orElse(getDefTempl());


        Rendered rendered = render(statusTempl, dto);
        return new NotificationData(
                StringUtils.firstNonBlank(dto.getEntityFriendlyName(), dto.getEntityId(), "nieznany"),
                StringUtils.firstNonBlank(dto.getEntityType(), dto.getEntityFriendlyName(), dto.getEntityId(), "nieznany"),
                rendered.msg(),
                TimeZoneUtils.toEpochSeconds(dto.getCurrTimestamp()),
                rendered.level()

        );
    }

    private String getDefTempl() {
        return ("""
                ${{
                'on'      : 'włączony',
                'off'     : 'wyłączony'
                }[currState]! currState}""");

    }

    public record Rendered(String msg, String level) {
    }

    /**
     * Renderuje szablon i odczytuje ustawioną w nim zmienną {@code level}. Każde wywołanie ma własny obiekt
     * Template - konsumentów kolejki jest kilku, wspólna nazwa w loaderze mieszała szablony między wątkami.
     */
    @SneakyThrows
    public Rendered render(String templateStr, Object context) {
        Template template = new Template(TEMPLATE_NAME, new StringReader(templateStr), cfg);
        StringWriter out = new StringWriter();
        Environment env = template.createProcessingEnvironment(context, out);
        env.process();
        String level = env.getMainNamespace().get("level") instanceof TemplateScalarModel m ? m.getAsString() : null;
        return new Rendered(out.toString(), level);
    }

    /** {@code dict(nr, kod)} w szablonie: opis ze słownika, "8.0" = "8"; brak wpisu = "nieznany kod". */
    private Object dict(List<?> args) throws TemplateModelException {
        if (args.size() != 2) throw new TemplateModelException("dict(nrSlownika, kod) - wymagane 2 argumenty");
        int num = Integer.parseInt(args.get(0).toString());
        String code = args.get(1).toString().replaceFirst("[.]0+$", "");
        return dictionaryRepo.findByDictNumAndCode(num, code)
                .map(DictionaryEntity::getValue).orElse("nieznany kod");
    }
}
