package co.edu.udistrital.acciones.m5ordenesejecucion.application.port.out;

import java.time.Instant;

public interface LimiteOrdenRepositoryPort {
    void bloquearUsuario(long user);

    long contar(long user, Instant from, Instant until);
}
