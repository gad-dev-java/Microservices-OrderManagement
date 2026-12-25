import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;

// JDK-only preparation: never reads the developer's runtime/*.env or cloud secrets.
class PrepareEnvironment {
    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !args[2].matches("[a-f0-9]{12}")) {
            throw new IllegalArgumentException("Expected: env-file report-directory run-id");
        }
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keys = generator.generateKeyPair();
        var random = new SecureRandom();
        var values = new LinkedHashMap<String, String>();
        values.put("E2E_RUN_ID", args[2]);
        values.put("E2E_REPORT_DIR", Path.of(args[1]).toAbsolutePath().toString().replace('\\', '/'));
        values.put("E2E_DB_PASSWORD", password(random));
        values.put("E2E_ADMIN_EMAIL", "e2e-admin@example.invalid");
        values.put("E2E_ADMIN_PASSWORD", password(random));
        values.put("E2E_CUSTOMER_EMAIL", "e2e-customer-" + args[2] + "@example.invalid");
        values.put("E2E_CUSTOMER_PASSWORD", password(random));
        values.put("OAUTH_CLIENT_SECRET", password(random));
        values.put("OAUTH_PUBLIC_KEY", Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        values.put("OAUTH_PRIVATE_KEY", Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()));
        var content = new StringBuilder();
        values.forEach((name, value) -> content.append(name).append('=').append(value).append('\n'));
        Path envFile = Path.of(args[0]);
        Files.createDirectories(envFile.toAbsolutePath().getParent());
        Files.writeString(envFile, content, StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(envFile, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
            // Windows uses ACLs; this generated file remains inside the ignored E2E directory.
        }
        if ("true".equals(System.getenv("GITHUB_ACTIONS"))) {
            values.forEach((name, value) -> {
                if (name.endsWith("PASSWORD") || name.endsWith("SECRET") || name.endsWith("KEY")) {
                    System.out.println("::add-mask::" + value);
                }
            });
        }
        System.out.println("Prepared isolated E2E credentials and RSA keys.");
    }

    private static String password(SecureRandom random) {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return "Ci!" + HexFormat.of().formatHex(bytes);
    }
}
