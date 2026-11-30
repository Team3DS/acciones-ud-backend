package co.edu.udistrital.acciones.m2cuentasfondos.application.port.out;

public interface AutorizacionReservaPort {
  void validarProtegida(long reservationId, long userId);
}
