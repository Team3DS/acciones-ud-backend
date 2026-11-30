package co.edu.udistrital.acciones.m2cuentasfondos.application.port.out;

import co.edu.udistrital.acciones.m2cuentasfondos.domain.Reserva;

public interface ProteccionReservaPort {
  boolean permiteExpirar(Reserva reserva);
}
