package io.agenticbox.sandbox.shared;

import io.agenticbox.sandbox.error.SandboxWorkspaceArchiveReadError;
import io.agenticbox.sandbox.error.SandboxWorkspaceReadNotFoundError;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Sandbox path existence probes. Mirrors {@code sandbox/shared/pathProbe.ts}: a plain
 * {@code test -e} probe, a symlink-resolving shell fallback that distinguishes "missing" from
 * "unreadable", and the diagnostic classification that decides which of the two it is.
 *
 * <p>TypeScript runs the command asynchronously; the JVM form takes a synchronous
 * {@link CommandRunner}. Callers on an async transport can block on their command future inside the
 * runner.</p>
 */
public final class SandboxPathProbe {

    private static final String READ_PATH_PROBE_SCRIPT = """
            # OPENAI_AGENTS_READ_PATH_PROBE_V1
            LC_ALL=C
            export LC_ALL
            original_path=$path
            resolved_path=
            symlink_depth=0
            lookup_retries=0

            resolve_probe_path() {
              if [ "$symlink_depth" -gt 40 ] || [ "${#1}" -gt 4095 ]; then
                return 2
              fi
              if [ "$1" = / ]; then
                resolved_path=/
                return 0
              fi

              parent=${1%/*}
              if [ -z "$parent" ] || [ "$parent" = "$1" ]; then
                parent=/
              fi
              resolve_probe_path "$parent" || return 2
              resolved_parent=$resolved_path
              base=${1##*/}
              if [ "${#base}" -gt 255 ]; then
                return 2
              fi
              if [ "$resolved_parent" = / ]; then
                candidate=/$base
              else
                candidate=$resolved_parent/$base
              fi

              if [ -L "$candidate" ]; then
                target_with_marker=$(readlink -n "$candidate" && printf .) || return 2
                target=${target_with_marker%.}
                symlink_depth=$((symlink_depth + 1))
                if [ "$symlink_depth" -gt 40 ]; then
                  return 2
                fi
                case "$target" in
                  /*) resolve_probe_path "$target" ;;
                  *) resolve_probe_path "$resolved_parent/$target" ;;
                esac
                return $?
              fi

              resolved_path=$candidate
            }

            resolve_probe_path "$path" || exit 2
            path=$resolved_path
            candidate=$path
            child=

            while :; do
              if [ -e "$candidate" ]; then
                if [ "$candidate" = "$path" ]; then
                  exit 0
                fi
                if [ ! -d "$candidate" ] || [ ! -x "$candidate" ]; then
                  exit 2
                fi
                lookup_result=$(
                  find "$child" -prune -print 2>&1 >/dev/null
                  lookup_status=$?
                  printf '.%s' "$lookup_status"
                )
                lookup_status=${lookup_result##*.}
                lookup_error=${lookup_result%.*}
                if [ "$lookup_status" -eq 0 ]; then
                  if [ "$lookup_retries" -ge 1 ]; then
                    exit 2
                  fi
                  lookup_retries=$((lookup_retries + 1))
                  resolved_path=
                  symlink_depth=0
                  resolve_probe_path "$original_path" || exit 2
                  path=$resolved_path
                  candidate=$path
                  child=
                  continue
                fi
                if [ "$lookup_status" -eq 1 ]; then
                  lookup_error=$(printf %s "$lookup_error")
                  case "$lookup_error" in
                    *": No such file or directory") exit 1 ;;
                  esac
                fi
                exit 2
              fi
              if [ "$candidate" = / ]; then
                exit 2
              fi
              child=$candidate
              candidate=${candidate%/*}
              if [ -z "$candidate" ]; then
                candidate=/
              fi
            done
            """;

    private static final Pattern MISSING_DIAGNOSTIC = Pattern.compile(
            "no such file or directory|not found|does not exist|missing(?: path| file)?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private SandboxPathProbe() {}

    /** The symlink-resolving probe script, exposed for tests and diagnostics. */
    public static String readPathProbeScript() {
        return READ_PATH_PROBE_SCRIPT;
    }

    /** Result of a probe command. Mirrors {@code SandboxPathProbeResult}. */
    public record SandboxPathProbeResult(
            Integer status,
            String stdout,
            String stderr,
            String signal,
            boolean timedOut,
            Throwable error) {

        public static SandboxPathProbeResult exit(int status) {
            return new SandboxPathProbeResult(status, "", "", null, false, null);
        }

        public static SandboxPathProbeResult failed(Throwable error) {
            return new SandboxPathProbeResult(null, "", "", null, false, error);
        }

        public SandboxPathProbeResult withOutput(String stdout, String stderr) {
            return new SandboxPathProbeResult(status, stdout, stderr, signal, timedOut, error);
        }

        /** Whether the command itself failed rather than returning a status. */
        public boolean hasProcessFailure() {
            return timedOut || signal != null || error != null;
        }
    }

    /** Runs one shell command inside the sandbox. Mirrors the {@code runCommand} option. */
    @FunctionalInterface
    public interface CommandRunner {
        SandboxPathProbeResult run(String command);
    }

    /** Options of the probes. Mirrors {@code SandboxPathProbeOptions}. */
    public record SandboxPathProbeOptions(
            String path, CommandRunner runCommand, Function<SandboxPathProbeResult, RuntimeException> createError) {

        public SandboxPathProbeOptions {
            path = Objects.requireNonNull(path, "path");
            runCommand = Objects.requireNonNull(runCommand, "runCommand");
        }

        public static SandboxPathProbeOptions of(String path, CommandRunner runCommand) {
            return new SandboxPathProbeOptions(path, runCommand, null);
        }

        public SandboxPathProbeOptions withCreateError(
                Function<SandboxPathProbeResult, RuntimeException> createError) {
            return new SandboxPathProbeOptions(path, runCommand, createError);
        }
    }

    /** True for a workspace-read "not found" failure. Mirrors {@code isSandboxPathNotFoundError}. */
    public static boolean isSandboxPathNotFoundError(Throwable error) {
        if (error == null) {
            return false;
        }
        try {
            if (error instanceof SandboxWorkspaceReadNotFoundError) {
                return true;
            }
            if (error instanceof io.agenticbox.error.UserError userError) {
                Map<String, Object> details = userError instanceof io.agenticbox.sandbox.error.SandboxError sandbox
                        ? sandbox.details()
                        : Map.of();
                Object code = details.get("code");
                return "ENOENT".equals(code) || "workspace_read_not_found".equals(code);
            }
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Probes whether a sandbox path exists, following symlinks. Mirrors
     * {@code probeSandboxPathExists}: a clean {@code test -e} success is authoritative, a
     * {@code status 1} diagnostic is classified as missing or as an unreadable path, and anything
     * else is re-probed with the symlink-resolving script before failing.
     */
    public static boolean probeSandboxPathExists(SandboxPathProbeOptions options) {
        String quotedPath = shellQuote(options.path());
        SandboxPathProbeResult initial = options.runCommand().run("test -e " + quotedPath);
        if (Objects.equals(initial.status(), 0) && !initial.hasProcessFailure()) {
            return true;
        }
        if (!Objects.equals(initial.status(), 1) || initial.hasProcessFailure()) {
            throw createPathProbeError(options, initial);
        }

        String diagnostic = pathProbeDiagnostic(initial);
        if (diagnostic.isEmpty() && !trimmed(initial.stdout()).isEmpty()) {
            throw createPathProbeError(options, initial);
        }
        if (!diagnostic.isEmpty()) {
            if (isMissingPathDiagnostic(diagnostic, options.path())) {
                return false;
            }
            if (!hasMissingPathDiagnostic(diagnostic)) {
                throw createPathProbeError(options, initial);
            }
        }

        SandboxPathProbeResult result = options.runCommand().run(
                "test -e " + quotedPath + " || (path=" + quotedPath + "; " + READ_PATH_PROBE_SCRIPT + ")");
        if (Objects.equals(result.status(), 0) && !result.hasProcessFailure()) {
            return true;
        }
        if (Objects.equals(result.status(), 1) && !result.hasProcessFailure()) {
            String probeDiagnostic = pathProbeDiagnostic(result);
            if ((trimmed(result.stdout()).isEmpty() && probeDiagnostic.isEmpty())
                    || isMissingPathDiagnostic(probeDiagnostic, options.path())) {
                return false;
            }
        }
        throw createPathProbeError(options, result);
    }

    /**
     * Probes whether a path is a readable and searchable directory. Mirrors
     * {@code probeSandboxDirectoryExists}: a silent {@code status 1} means "not a directory",
     * anything else is an error.
     */
    public static boolean probeSandboxDirectoryExists(SandboxPathProbeOptions options) {
        if (!probeSandboxPathExists(options)) {
            return false;
        }
        String quotedPath = shellQuote(options.path());
        SandboxPathProbeResult result = options.runCommand().run(
                "test -d " + quotedPath + " && test -x " + quotedPath);
        if (Objects.equals(result.status(), 0) && !result.hasProcessFailure()) {
            return true;
        }
        if (Objects.equals(result.status(), 1)
                && !result.hasProcessFailure()
                && trimmed(result.stdout()).isEmpty()
                && trimmed(result.stderr()).isEmpty()) {
            return false;
        }
        throw createPathProbeError(options, result);
    }

    private static String pathProbeDiagnostic(SandboxPathProbeResult result) {
        return trimmed(result.stderr());
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.strip();
    }

    private static boolean hasMissingPathDiagnostic(String diagnostic) {
        return MISSING_DIAGNOSTIC.matcher(diagnostic).find();
    }

    /** True when the diagnostic names the probed path as missing. Mirrors {@code isMissingPathDiagnostic}. */
    public static boolean isMissingPathDiagnostic(String diagnostic, String path) {
        if (diagnostic == null || !hasMissingPathDiagnostic(diagnostic)) {
            return false;
        }
        String pathExpression = "[\"'`]?" + Pattern.quote(path) + "[\"'`]?";
        String missingExpression = "(?:no such file or directory|not found|does not exist|missing(?: path| file)?)";
        String expression = "(?:" + pathExpression + "\\s*:\\s*" + missingExpression
                + "|" + pathExpression + "\\s+(?:was\\s+)?" + missingExpression
                + "|" + missingExpression + "\\s*:?\\s*" + pathExpression
                + ")(?:$|[\\s.;])";
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(diagnostic)
                .find();
    }

    /** Builds the archive-read error reporting why the probe could not decide. */
    public static RuntimeException createPathProbeError(
            SandboxPathProbeOptions options, SandboxPathProbeResult result) {
        if (options.createError() != null) {
            return options.createError().apply(result);
        }
        String diagnostic = pathProbeDiagnostic(result);
        String suffix = diagnostic.isEmpty() ? "" : ": " + diagnostic;
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("path", options.path());
        details.put("status", result.status());
        details.put("signal", result.signal());
        details.put("timedOut", result.timedOut());
        details.put("stdoutBytes", options.path() == null ? 0 : length(result.stdout()));
        return new SandboxWorkspaceArchiveReadError(
                "Failed to determine whether sandbox path exists: " + options.path() + suffix, details);
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    /** POSIX single-quote quoting. Mirrors {@code shellQuote} from {@code shared/shell.ts}. */
    public static String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }
}
