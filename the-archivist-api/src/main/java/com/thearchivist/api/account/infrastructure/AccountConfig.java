package com.thearchivist.api.account.infrastructure;

import com.thearchivist.api.account.application.services.AccountSettings;
import com.thearchivist.api.account.domain.models.Plan;
import com.thearchivist.api.account.domain.ports.out.PasswordHasherPort;
import com.thearchivist.api.account.domain.ports.out.PaymentGatewayPort;
import com.thearchivist.api.account.infrastructure.billing.DisabledPaymentGateway;
import com.thearchivist.api.account.infrastructure.billing.SandboxPaymentGateway;
import com.thearchivist.api.account.infrastructure.security.Pbkdf2PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Piezas de cuentas que salen de la configuración: reloj, hash de contraseñas, planes y pasarela de pago. */
@Configuration
public class AccountConfig {

    private static final Logger log = LoggerFactory.getLogger(AccountConfig.class);

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public PasswordHasherPort passwordHasher(@Value("${archivist.auth.pbkdf2-iterations:600000}") int iterations) {
        return new Pbkdf2PasswordHasher(iterations);
    }

    /**
     * {@code archivist.billing.plans} = CODIGO:centavos:días separados por comas, en {@code archivist.billing.currency}.
     */
    @Bean
    public AccountSettings accountSettings(@Value("${archivist.web.base-url:http://localhost:5173}") String baseUrl,
                                           @Value("${archivist.billing.currency:USD}") String currency,
                                           @Value("${archivist.billing.plans:MONTHLY:170:30,SEMIANNUAL:840:182,ANNUAL:1200:365}") String plans) {
        List<Plan> list = Arrays.stream(plans.split(","))
                .map(String::trim).filter(s -> !s.isEmpty())
                .map(s -> s.split(":"))
                .filter(p -> p.length == 3)
                .map(p -> new Plan(p[0].trim().toUpperCase(Locale.ROOT), Integer.parseInt(p[1].trim()),
                        currency.trim().toUpperCase(Locale.ROOT), Integer.parseInt(p[2].trim())))
                .toList();
        return AccountSettings.defaults(baseUrl, list);
    }

    /** {@code archivist.billing.provider}: none (por defecto) o sandbox. Las pasarelas reales se agregan aquí. */
    @Bean
    public PaymentGatewayPort paymentGateway(@Value("${archivist.billing.provider:none}") String provider,
                                             @Value("${archivist.web.base-url:http://localhost:5173}") String baseUrl) {
        return switch (provider.trim().toLowerCase(Locale.ROOT)) {
            case "sandbox" -> {
                log.warn("PAGOS DE PRUEBA ACTIVOS (archivist.billing.provider=sandbox): no lo uses en producción.");
                yield new SandboxPaymentGateway(baseUrl);
            }
            default -> new DisabledPaymentGateway();
        };
    }
}
