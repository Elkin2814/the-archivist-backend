package com.thearchivist.api.account.domain.ports.out;

/** Hash de contraseñas con sal; el formato guardado incluye algoritmo y costo para poder subirlo después. */
public interface PasswordHasherPort {

    String hash(String password);

    boolean matches(String password, String stored);

    /** True si el hash se hizo con parámetros más débiles que los actuales (conviene rehacerlo al iniciar sesión). */
    boolean needsRehash(String stored);
}
