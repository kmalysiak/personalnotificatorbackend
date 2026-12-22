package pl.kmalysiak.notificator.utils;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/**
 * Shared mapper for the WS protocol, HA events and the history in {@code ha_entity.payload}.
 * The JSON shape is guarded by {@code JsonContractTest}. Errors are the unchecked {@code JacksonException}.
 */
public final class CustomObjectMapper {

    private static final ObjectMapper MAPPER = create();

    private CustomObjectMapper() {
    }

    private static ObjectMapper create() {
        SimpleModule module = new SimpleModule();
        module.addDeserializer(LocalDateTime.class, new WarsawLocalDateTimeDeserializer());

        return JsonMapper.builder()
                .addModule(module)
                // Ignore unknown fields (important for evolving JSON)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                // Jackson 3 rejects anything after the end of the object by default - the HA event would be lost
                .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                // Jackson 3 sorts fields alphabetically by default - keep declaration order
                .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .build();
    }

    public static <T> T fromJson(String str, Class<T> clz) {
        return MAPPER.readValue(str, clz);
    }

    public static <T> T mapObject(Object obj, Class<T> clz) {
        String str = MAPPER.writeValueAsString(obj);
        return MAPPER.readValue(str, clz);
    }

    public static ObjectMapper get() {
        return MAPPER;
    }

    public static JsonNode readTree(String payload) {
        return MAPPER.readTree(payload);
    }

    public static String writeValueAsString(Object payload) {
        return MAPPER.writeValueAsString(payload);
    }

    /**
     * Accepts a timestamp without an offset ({@code 2026-01-10T16:38:03.312727}) and with one
     * ({@code 2026-01-10T16:38:03.312727+00:00}, {@code ...Z}) - the latter is converted to Warsaw time.
     */
    private static final class WarsawLocalDateTimeDeserializer extends ValueDeserializer<LocalDateTime> {
        @Override
        public LocalDateTime deserialize(JsonParser p, DeserializationContext ctxt) {
            String value = p.getString();
            if (value.endsWith("Z") || value.contains("+")) {
                return OffsetDateTime.parse(value).atZoneSameInstant(TimeZoneUtils.TIME_Z_WARSAW).toLocalDateTime();
            }
            return LocalDateTime.parse(value);
        }
    }
}
