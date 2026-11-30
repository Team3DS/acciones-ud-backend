package co.edu.udistrital.acciones.m1identidad.application.service;

public class MfaLockedException extends RuntimeException {
    public MfaLockedException() {
        super("El acceso está bloqueado durante 15 minutos por intentos de verificación fallidos. Intenta de nuevo después de ese plazo.");
    }
}
