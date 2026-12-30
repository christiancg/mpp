package org.ccg.mpp.client;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import org.ccg.mpp.client.mcp.McpServer;
import org.ccg.mpp.config.ConfigKey;

public final class ClientMain {
    public static final String USAGE = String.format("Usage:%n" + "  java -jar mpp.jar --shell   [connection]%n"
            + "  java -jar mpp.jar --exec '<json>' [--exec '<json>' ...] [connection]%n"
            + "  java -jar mpp.jar --exec [connection]                          < requests.jsonl%n"
            + "  java -jar mpp.jar --dump [--projects a,b | --collections project.coll,...] [--compress]"
            + " [--no-files] [connection] > backup.jsonl%n"
            + "  java -jar mpp.jar --restore [connection]                       < backup.jsonl%n"
            + "  java -jar mpp.jar --health [connection]%n"
            + "  java -jar mpp.jar --upload <local directory> --project <name> --to <remote directory>"
            + " [--delete-extra] [connection]%n"
            + "  java -jar mpp.jar --download <remote directory> --project <name> --to <local directory>"
            + " [--overwrite] [connection]%n"
            + "  java -jar mpp.jar --push <mirror directory> --project <name> [--with-shared] [connection]%n"
            + "  java -jar mpp.jar --test [paths...] --project <name> [--test-name-pattern <regex>]..."
            + " [--junit <file>] [connection]%n" + "  java -jar mpp.jar --mcp [--local-root <directory>] [connection]%n"
            + "%n" + "Connection:%n" + "  --host <host>          default %s%n" + "  --port <port>          default %s%n"
            + "  --user <user>          default %s%n"
            + "  --password <password>  or the %s environment variable; --shell prompts on a terminal%n"
            + "  --tls [--insecure]     TLS, verified against the JVM trust store unless --insecure%n" + "%n"
            + "Exit codes: 0 success, 1 a request, the dump/restore, the transfer or the push failed, a test"
            + " failed or the server is not READY, 2 usage error, 3 cannot connect or authenticate%n",
            ClientOptions.DEFAULT_HOST, ConfigKey.PORT.defaultValue(), ClientOptions.DEFAULT_USER,
            ClientOptions.PASSWORD_ENV);

    public static final String INSECURE_WARNING = "WARNING: --insecure is active: the server's TLS certificate and host"
            + " name are not verified, so anyone on the network path can read the password and the data";

    private ClientMain() {
    }

    public static boolean isClientInvocation(String[] args) {
        return args.length > 0 && args[0].startsWith("--");
    }

    public static int run(String[] args) {
        return run(args, System.getenv(), System.in, System.out, System.err);
    }

    public static int run(String[] args, Map<String, String> env, InputStream in, PrintStream out, PrintStream err) {
        try {
            final var options = ClientOptions.parse(args, env);
            if (options.insecure()) {
                err.println(INSECURE_WARNING);
            }
            final var password = needsPassword(options) ? passwordFor(options) : null;
            try (var connection = Connection.open(options)) {
                if (password != null) {
                    connection.authenticate(options.user(), password);
                }
                return dispatch(options, password, connection, env, in, out, err);
            }
        } catch (ClientException e) {
            err.println(e.getMessage());
            if (e.exitCode() == ClientException.USAGE) {
                err.print(USAGE);
            }
            return e.exitCode();
        } finally {
            out.flush();
            err.flush();
        }
    }

    private static boolean needsPassword(ClientOptions options) {
        return options.mode() != ClientMode.HEALTH;
    }

    private static String passwordFor(ClientOptions options) {
        if (options.password() != null) {
            return options.password();
        }
        final var console = System.console();
        if (options.mode() == ClientMode.SHELL && console != null && console.isTerminal()) {
            final var typed = console.readPassword("Password: ");
            if (typed != null) {
                return new String(typed);
            }
        }
        throw ClientOptions.usage("a password is required: pass --password or set " + ClientOptions.PASSWORD_ENV);
    }

    private static int dispatch(ClientOptions options, String password, Connection connection, Map<String, String> env,
            InputStream in, PrintStream out, PrintStream err) {
        return switch (options.mode()) {
            case SHELL -> new Shell(connection, in, out).run();
            case EXEC -> new RequestRunner(connection, out, true, false).run(requestsOf(options, in));
            case DUMP -> new Dump(connection, options, out, err).run();
            case RESTORE -> new Restore(connection, in, err).run();
            case HEALTH -> Health.check(connection, out);
            case UPLOAD -> new Upload(connection, options.transfer(), err).run();
            case DOWNLOAD -> new Download(connection, options.transfer(), err).run();
            case PUSH -> new Push(connection, options.push(), err).run();
            case TEST -> new TestCommand(connection, options.tests(), env, out, err).run();
            case MCP -> McpServer.serve(options, password, connection, in, out, err);
        };
    }

    private static Iterator<String> requestsOf(ClientOptions options, InputStream in) {
        if (!options.requests().isEmpty()) {
            return options.requests().iterator();
        }
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().iterator();
    }
}
