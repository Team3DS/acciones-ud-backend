package co.edu.udistrital.acciones.gateway;

import java.net.URI;
import java.util.Collection;
import java.util.Set;
import org.springframework.http.HttpMethod;

/** Personal investment APIs are separate from platform management and account maintenance. */
final class ManagementAccessPolicy {
    private static final Set<String> MANAGEMENT_ROLES = Set.of("ADMIN", "ADMINISTRADOR", "DIRECTIVO");
    private static final Set<String> READ_PATHS = Set.of(
            "/api/v1/users/me", "/api/v1/profile", "/api/v1/notifications",
            "/api/v1/notifications/unread-count",
            "/api/v1/reports/dashboard", "/api/v1/directivo/dashboard");

    private ManagementAccessPolicy() {}

    static boolean isManagement(Collection<?> roles) {
        return roles.stream().anyMatch(role -> role instanceof String name
                && MANAGEMENT_ROLES.contains(name.startsWith("ROLE_") ? name.substring(5) : name));
    }

    static boolean allows(HttpMethod method, URI uri) {
        String path = canonicalPath(uri);
        if (path == null) return false;
        // These namespaces keep their own controller authorization and ownership checks.
        if (path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/admin/")) return true;
        if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method)) return READ_PATHS.contains(path);
        if (HttpMethod.PUT.equals(method)) return path.equals("/api/v1/users/me") || path.equals("/api/v1/profile");
        if (HttpMethod.POST.equals(method)) return path.equals("/api/v1/users/me/password");
        return HttpMethod.PATCH.equals(method)
                && path.matches("/api/v1/notifications/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}/read");
    }

    private static String canonicalPath(URI uri) {
        String path = uri.getRawPath();
        // Management routes use unescaped ASCII segments. Reject ambiguous separators,
        // dot segments and matrix parameters before any downstream path decoding occurs.
        if (path == null || !path.startsWith("/api/v1/")
                || !path.matches("/[A-Za-z0-9/_.-]+") || path.contains("//")) return null;
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")) return null;
        }
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}
