package co.edu.udistrital.acciones.m8notificaciones.domain;

import java.util.UUID;

public record HiloCorreoOrden(UUID deliveryId, String providerId, String messageId) {}
