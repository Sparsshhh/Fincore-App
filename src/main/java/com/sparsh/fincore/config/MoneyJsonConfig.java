package com.sparsh.fincore.config;

import java.math.BigDecimal;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * Every amount leaves this API as a JSON string, "30.00", never as a number (decision 0031).
 * <p>
 * A JSON number is read by JavaScript as a 64-bit float, which holds only about 15 to 16 significant digits, and
 * the balance ceiling is 1e12 with 2 decimals (15 digits). Close to the ceiling a browser would silently show a
 * different amount than the server holds, and a client that adds floats would drift by fractions. A string cannot
 * be misread: the client has to parse it with a decimal type on purpose.
 * <p>
 * One rule for the whole API, registered once on the shared mapper, so a future endpoint cannot forget it.
 * toPlainString, never toString: the latter may produce "1E+3".
 */
@Configuration
class MoneyJsonConfig {

    @Bean
    JsonMapperBuilderCustomizer amountsAsStrings() {
        return builder -> builder.addModule(new SimpleModule().addSerializer(BigDecimal.class, new PlainStringSerializer()));
    }

    private static final class PlainStringSerializer extends StdSerializer<BigDecimal> {

        PlainStringSerializer() {
            super(BigDecimal.class);
        }

        @Override
        public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
            generator.writeString(value.toPlainString());
        }
    }
}
