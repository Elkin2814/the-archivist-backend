package com.thearchivist.api.account.infrastructure.mail;

import com.thearchivist.api.account.domain.ports.out.MailPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Envía los correos por SMTP (Spring Mail). Para una cuenta de Google: {@code spring.mail.host=smtp.gmail.com},
 * puerto 587 con STARTTLS, el correo como usuario y una "contraseña de aplicación" (no la contraseña normal).
 *
 * <p>El envío va en un hilo aparte: así la respuesta tarda lo mismo haya o no correo que mandar (no delata cuentas)
 * y un SMTP lento no frena la página. Sin SMTP configurado no se envía nada; con
 * {@code archivist.mail.log-links=true} (solo desarrollo) el contenido se escribe en el log para probar los enlaces.
 */
@Component
public class SmtpMailAdapter implements MailPort {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailAdapter.class);

    private final ObjectProvider<JavaMailSender> sender;
    private final String from;
    private final boolean logLinks;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "account-mail");
        t.setDaemon(true);
        return t;
    });

    public SmtpMailAdapter(ObjectProvider<JavaMailSender> sender,
                           @Value("${archivist.mail.from:${spring.mail.username:}}") String from,
                           @Value("${archivist.mail.log-links:false}") boolean logLinks) {
        this.sender = sender;
        this.from = from;
        this.logLinks = logLinks;
    }

    @Override
    public void send(String to, String subject, String body) {
        executor.execute(() -> deliver(to, subject, body));
    }

    private void deliver(String to, String subject, String body) {
        JavaMailSender mail = sender.getIfAvailable();
        if (mail == null || from == null || from.isBlank()) {
            if (logLinks) {
                log.info("[correo sin SMTP] Para {} · {}\n{}", to, subject, body);
            } else {
                log.warn("Correo no enviado (configura spring.mail.* y archivist.mail.from): {} · {}", mask(to), subject);
            }
            return;
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject(subject);
            message.setText(body);
            mail.send(message);
        } catch (RuntimeException e) {
            log.warn("No se pudo enviar el correo a {}: {}", mask(to), e.getMessage());
        }
    }

    /** "el***@gmail.com": el log nunca lleva el correo completo. */
    static String mask(String email) {
        int at = email == null ? -1 : email.indexOf('@');
        if (at <= 0) return "***";
        return email.substring(0, Math.min(2, at)) + "***" + email.substring(at);
    }
}
