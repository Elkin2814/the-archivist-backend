package com.thearchivist.api.account.domain.ports.out;

/** Envío de correos de texto (verificación, recuperación, avisos). */
public interface MailPort {

    void send(String to, String subject, String body);
}
