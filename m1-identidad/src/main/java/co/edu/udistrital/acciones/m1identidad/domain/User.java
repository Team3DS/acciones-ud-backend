package co.edu.udistrital.acciones.m1identidad.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "usuario", uniqueConstraints = @UniqueConstraint(
        name = "ux_usuario_numero_documento_hash", columnNames = "numero_documento_hash"))
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String nombres;

    @Column(nullable = false, length = 100)
    private String apellidos;

    @Column(nullable = false, length = 30)
    private String tipoDocumento;

    @Column(nullable = false)
    private byte[] numeroDocumentoCifrado;

    @Column(nullable = false)
    private byte[] numeroDocumentoHash;

    @Column(nullable = false, length = 254, unique = true)
    private String correo;

    private OffsetDateTime correoVerificadoEn;

    @Column(nullable = false)
    private byte[] celularCifrado;

    @Column(nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false, length = 30)
    private String nivelInversionista;

    @Column(nullable = false, length = 30)
    private String estadoUsuario = "PENDIENTE_VERIFICACION";

    @Column(nullable = false)
    private Boolean solicitaReporteMensual = false;

    @Column(nullable = false)
    private Boolean aceptoPoliticaDatos = true;

    @Column(nullable = false)
    private OffsetDateTime politicaAceptadaEn;

    private String ipRegistro;

    @Column(nullable = false)
    private OffsetDateTime creadoEn;

    private OffsetDateTime actualizadoEn;

    public User() {}

    public static User create() {
        return new User();
    }

    public Long getId() { return id; }
    public String getNombres() { return nombres; }
    public String getApellidos() { return apellidos; }
    public String getCorreo() { return correo; }
    public byte[] getNumeroDocumentoHash() { return numeroDocumentoHash; }
    public String getNivelInversionista() { return nivelInversionista; }
    public String getEstadoUsuario() { return estadoUsuario; }
    public Boolean getSolicitaReporteMensual() { return solicitaReporteMensual; }

    public void setNombres(String nombres) { this.nombres = nombres; }
    public void setApellidos(String apellidos) { this.apellidos = apellidos; }
    public void setTipoDocumento(String tipoDocumento) { this.tipoDocumento = tipoDocumento; }
    public void setCorreo(String correo) { this.correo = correo; }
    public void setNivelInversionista(String nivelInversionista) { this.nivelInversionista = nivelInversionista; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getPasswordHash() { return passwordHash; }

    public void setNumeroDocumentoCifrado(byte[] numeroDocumentoCifrado) { this.numeroDocumentoCifrado = numeroDocumentoCifrado; }
    public void setNumeroDocumentoHash(byte[] numeroDocumentoHash) { this.numeroDocumentoHash = numeroDocumentoHash; }
    public void setCelularCifrado(byte[] celularCifrado) { this.celularCifrado = celularCifrado; }
    public void setIpRegistro(String ipRegistro) { this.ipRegistro = ipRegistro; }
    public void setCreadoEn(OffsetDateTime creadoEn) { this.creadoEn = creadoEn; }
    public void setActualizadoEn(OffsetDateTime actualizadoEn) { this.actualizadoEn = actualizadoEn; }
    public void setPoliticaAceptadaEn(OffsetDateTime politicaAceptadaEn) { this.politicaAceptadaEn = politicaAceptadaEn; }
    public void setAceptoPoliticaDatos(Boolean aceptoPoliticaDatos) { this.aceptoPoliticaDatos = aceptoPoliticaDatos; }
    public void setSolicitaReporteMensual(Boolean solicitaReporteMensual) { this.solicitaReporteMensual = solicitaReporteMensual; }
    public void setEstadoUsuario(String estadoUsuario) { this.estadoUsuario = estadoUsuario; }
    public void setCorreoVerificadoEn(OffsetDateTime correoVerificadoEn) { this.correoVerificadoEn = correoVerificadoEn; }
}
