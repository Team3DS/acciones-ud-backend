package co.edu.udistrital.acciones.m8notificaciones.application.service;

import co.edu.udistrital.acciones.m8notificaciones.application.port.out.AvisosRepositoryPort;
import co.edu.udistrital.acciones.m8notificaciones.application.port.out.CorreoException;
import co.edu.udistrital.acciones.m8notificaciones.application.port.out.CorreoPort;
import co.edu.udistrital.acciones.m8notificaciones.application.port.out.ServiciosPort;
import co.edu.udistrital.acciones.m8notificaciones.domain.AvisoException;
import co.edu.udistrital.acciones.m8notificaciones.domain.Correo;
import co.edu.udistrital.acciones.m8notificaciones.domain.EntregaCorreo;
import co.edu.udistrital.acciones.m8notificaciones.domain.HiloCorreoOrden;
import co.edu.udistrital.acciones.m8notificaciones.infrastructure.security.CifradoCorreo;
import co.edu.udistrital.acciones.m8notificaciones.infrastructure.publicid.PublicNotificationIds;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;

@Service
public class EntregasService {
    private static final Logger LOG = LoggerFactory.getLogger(EntregasService.class);
    private final AvisosRepositoryPort repository;
    private final CifradoCorreo encryption;
    private final CorreoPort transport;
    private final ServiciosPort services;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final PublicNotificationIds publicIds;

    public EntregasService(
            AvisosRepositoryPort repository,
            CifradoCorreo encryption,
            CorreoPort transport,
            ServiciosPort services,
            Clock clock,
            PlatformTransactionManager manager, PublicNotificationIds publicIds) {
        this.repository = repository;
        this.encryption = encryption;
        this.transport = transport;
        this.services = services;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
        this.publicIds = publicIds;
    }

    public int procesar(int limit) {
        int processed = 0;
        for (int n = 0; n < Math.min(limit, 100); n++) {
            Boolean found =
                    transaction.execute(
                            status -> {
                                var delivery = repository.bloquearCorreo();
                                delivery.ifPresent(this::enviar);
                                return delivery.isPresent();
                            });
            if (!Boolean.TRUE.equals(found)) {
                break;
            }
            processed++;
        }
        return processed;
    }

    private void enviar(EntregaCorreo delivery) {
        if (!delivery.expiresAt().isAfter(clock.instant())) {
            repository.correoFallido(delivery.id(), "EXPIRADO", "VENTANA_AGOTADA", clock.instant());
            return;
        }
        try {
            Correo mail = encryption.descifrar(delivery.encryptedContent());
            String safeHtml = publicIds.text(mail.userId(), mail.html());
            String safeSubject = publicIds.text(mail.userId(), mail.subject());
            boolean frozen = delivery.attempts() > 0 || delivery.prepared();
            boolean representationChanged = !java.util.Objects.equals(safeHtml, mail.html()) || !java.util.Objects.equals(safeSubject, mail.subject());
            if (representationChanged && frozen) {
                fallo(delivery, "REFERENCIA_LEGACY_REQUIERE_REVISION", false);
                return;
            }
            if (representationChanged) {
                mail = new Correo(mail.userId(), mail.to(), safeSubject, safeHtml, mail.inReplyTo(), mail.prepared());
                repository.fijarContenidoCorreo(delivery.id(), encryption.cifrar(mail));
            }
            if (delivery.prepared()) {
                mail =
                        new Correo(
                                mail.userId(),
                                mail.to(),
                                mail.subject(),
                                mail.html(),
                                delivery.inReplyTo(),
                                true);
            }
            HiloCorreoOrden thread = null;
            java.util.UUID publicOrder = publicIds.order(mail.userId(), delivery.orderId());
            if (delivery.orderId() != null) {
                if (!frozen) {
                    String html = mail.html().replaceAll("(?i)orden\\s*#?\\s*" + delivery.orderId() + "\\b", "orden " + (publicOrder == null ? "solicitada" : publicOrder));
                    mail = new Correo(mail.userId(), mail.to(), (mail.subject().startsWith("Re: ") ? "Re: " : "") + orderSubject(publicOrder), html, mail.inReplyTo(), mail.prepared());
                    repository.fijarContenidoCorreo(delivery.id(), encryption.cifrar(mail));
                }
                thread =
                        repository.bloquearHiloOrden(
                                mail.userId(), delivery.orderId(), delivery.id());
                if (!thread.deliveryId().equals(delivery.id()) && thread.providerId() == null) {
                    repository.posponerCorreo(delivery.id(), clock.instant().plusSeconds(10));
                    return;
                }
            }
            if (mail.to() == null || mail.to().isBlank()) {
                mail =
                        new Correo(
                                mail.userId(),
                                services.correoUsuario(mail.userId()),
                                mail.subject(),
                                mail.html(),
                                mail.inReplyTo(),
                                mail.prepared());
                repository.fijarContenidoCorreo(delivery.id(), encryption.cifrar(mail));
            }
            if (thread != null && !mail.prepared()) {
                boolean root = thread.deliveryId().equals(delivery.id());
                String messageId = root ? null : messageId(thread, delivery);
                mail =
                        new Correo(
                                mail.userId(),
                                mail.to(),
                                frozen ? mail.subject() : (root ? "" : "Re: ") + orderSubject(publicOrder),
                                mail.html(),
                                messageId,
                                true);
                repository.fijarHiloCorreo(delivery.id(), messageId);
                repository.fijarContenidoCorreo(delivery.id(), encryption.cifrar(mail));
            }
            String providerId = transport.enviar(delivery.id(), mail);
            if (thread != null && thread.deliveryId().equals(delivery.id())) {
                repository.fijarProveedorHilo(delivery.id(), providerId);
            }
            repository.correoEnviado(delivery.id(), providerId);
        } catch (CorreoException exception) {
            fallo(delivery, exception.getMessage(), exception.retryable());
        } catch (AvisoException exception) {
            fallo(delivery, "DESTINATARIO_NO_DISPONIBLE", exception.status() == 503);
        } catch (IllegalStateException exception) {
            fallo(delivery, "CONTENIDO_INVALIDO", false);
        }
    }

    private static String orderSubject(java.util.UUID reference) {
        return reference == null ? "Acciones UD - Actualización de tu orden" : "Acciones UD - Orden #" + reference;
    }

    private String messageId(HiloCorreoOrden thread, EntregaCorreo delivery) {
        if (thread.messageId() != null) {
            return thread.messageId();
        }
        try {
            String messageId = transport.messageId(thread.providerId());
            repository.fijarMessageIdHilo(thread.deliveryId(), messageId);
            return messageId;
        } catch (CorreoException exception) {
            if (exception.retryable() && delivery.attempts() < 4) {
                throw exception;
            }
            LOG.warn(
                    "correo_hilo_no_disponible entrega={} codigo={}",
                    delivery.id(),
                    exception.getMessage());
            return null;
        }
    }

    private void fallo(EntregaCorreo delivery, String code, boolean retryable) {
        String state = retryable && delivery.attempts() < 4 ? "PENDIENTE" : "FALLIDO";
        repository.correoFallido(
                delivery.id(),
                state,
                code,
                clock.instant().plus(Duration.ofSeconds(30L << Math.min(delivery.attempts(), 4))));
    }
}
