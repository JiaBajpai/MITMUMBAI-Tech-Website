package com.mittechkernel.backend.bootstrap;

import com.mittechkernel.backend.TechKernelApplication;
import com.mittechkernel.backend.modules.admin.service.InitialSuperAdminBootstrapService;
import com.mittechkernel.backend.modules.admin.service.LocalSuperAdminPasswordRecoveryService;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.io.Console;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;

/**
 * Local-development-only operator command; never invoked during normal
 * application startup. The production recovery safeguards in
 * {@link SuperAdminPasswordRecoveryCommand} are intentionally untouched: this
 * command refuses anything except exactly the local docker development
 * database (dev profile, loopback host, port 5433, database {@code tech_kernel}).
 */
public final class LocalSuperAdminPasswordRecoveryCommand {
    static final String OPT_IN_VARIABLE = "KERNEL_LOCAL_SUPER_ADMIN_RECOVERY";
    static final String CONFIRMATION_VARIABLE = "KERNEL_LOCAL_SUPER_ADMIN_RECOVERY_DATABASE_CONFIRMATION";

    private LocalSuperAdminPasswordRecoveryCommand() {}

    public static void main(String[] args) {
        if (args.length != 0 || !isExplicitlyEnabled(System.getenv(OPT_IN_VARIABLE))) {
            System.err.println("Refusing to run. Explicitly set KERNEL_LOCAL_SUPER_ADMIN_RECOVERY=true for this invocation.");
            System.exit(2);
        }
        Console console = System.console();
        if (!hasInteractiveConsole(console)) {
            System.err.println("A real interactive terminal is required for hidden password entry.");
            System.exit(2);
        }

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(TechKernelApplication.class)
                .web(WebApplicationType.NONE)
                .initializers(applicationContext -> requireLocalTarget(applicationContext.getEnvironment(),
                        System.getenv(CONFIRMATION_VARIABLE)))
                .run("--spring.profiles.active=dev", "--spring.flyway.enabled=false")) {
            console.printf("Local development recovery: this will replace the password of the existing SUPER_ADMIN account%n");
            console.printf("in the configured local database and revoke its sessions. Other accounts are untouched.%n");
            console.printf("Use a long, unique password; short or commonly guessed passwords are unsafe.%n");
            char[] password = console.readPassword("New password (12-128 characters): ");
            char[] confirmation = console.readPassword("Confirm new password: ");
            try {
                if (password == null || confirmation == null) throw new IllegalArgumentException("Password input was cancelled");
                InitialSuperAdminBootstrapService.validatePassword(password);
                if (!matches(password, confirmation)) {
                    throw new IllegalArgumentException("Password confirmation did not match");
                }
                context.getBean(LocalSuperAdminPasswordRecoveryService.class).recover(password);
                console.printf("Local password recovery completed for the existing Super Admin account. All existing sessions were revoked.%n");
            } finally {
                if (password != null) Arrays.fill(password, '\0');
                if (confirmation != null) Arrays.fill(confirmation, '\0');
            }
        } catch (RuntimeException failure) {
            System.err.println(safeFailureMessage(failure));
            System.exit(1);
        }
    }

    static boolean isExplicitlyEnabled(String value) { return "true".equals(value); }

    static boolean hasInteractiveConsole(Console console) { return console != null; }

    static String safeFailureMessage(RuntimeException failure) {
        String message = failure.getMessage();
        if (failure instanceof IllegalArgumentException && ("Password must be between 12 and 128 characters".equals(message)
                || "Password must not be blank".equals(message) || "Password confirmation did not match".equals(message)
                || "Password input was cancelled".equals(message))) return message;
        if (failure instanceof IllegalStateException && ("Local recovery requires exactly the dev profile.".equals(message)
                || "The existing Super Admin account was not found uniquely.".equals(message)
                || "The existing Super Admin account is inactive.".equals(message)
                || "The existing Super Admin account could not be updated.".equals(message)
                || (message != null && message.startsWith("Local recovery refused:")))) return message;
        return "Local Super Admin password recovery failed. Internal details and credentials were withheld.";
    }

    private static boolean matches(char[] left, char[] right) {
        ByteBuffer leftBuffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(left));
        ByteBuffer rightBuffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(right));
        byte[] a = new byte[leftBuffer.remaining()];
        byte[] b = new byte[rightBuffer.remaining()];
        leftBuffer.get(a);
        rightBuffer.get(b);
        try { return MessageDigest.isEqual(a, b); }
        finally {
            Arrays.fill(a, (byte) 0);
            Arrays.fill(b, (byte) 0);
            if (leftBuffer.hasArray()) Arrays.fill(leftBuffer.array(), (byte) 0);
            if (rightBuffer.hasArray()) Arrays.fill(rightBuffer.array(), (byte) 0);
        }
    }

    /**
     * Mirrors the production {@link SuperAdminPasswordRecoveryCommand#requireSafeTarget}
     * in reverse: only the explicit local docker development database is
     * accepted, and the operator must confirm the exact target.
     */
    static void requireLocalTarget(Environment environment, String confirmation) {
        if (!Set.of(environment.getActiveProfiles()).equals(Set.of("dev"))) {
            throw new IllegalStateException("Local recovery requires exactly the dev profile.");
        }
        String url = environment.getProperty("spring.datasource.url", "");
        try {
            if (!url.startsWith("jdbc:postgresql://")) throw new IllegalArgumentException();
            URI uri = URI.create(url.substring("jdbc:".length()));
            String host = uri.getHost();
            String path = uri.getPath();
            String database = path == null ? "" : path.replaceFirst("^/", "");
            int port = uri.getPort();
            boolean loopback = host != null && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1"));
            if (host == null || uri.getUserInfo() != null || !loopback
                    || port != 5433 || !"tech_kernel".equals(database)) throw new IllegalArgumentException();
            String expected = host + ":" + port + "/" + database;
            if (!expected.equals(confirmation)) throw new IllegalArgumentException();
        } catch (RuntimeException unsafe) {
            throw new IllegalStateException("Local recovery refused: confirm the exact configured local development host:port/database using " + CONFIRMATION_VARIABLE + ".");
        }
    }
}
