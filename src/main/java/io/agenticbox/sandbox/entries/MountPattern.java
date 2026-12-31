package io.agenticbox.sandbox.entries;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Typed view over the in-container mount {@code pattern} object, mirroring {@code MountPattern}
 * and its four named variants in {@code entries/types.ts}.
 *
 * <p>TypeScript declares {@code MountPattern} as an open record ({@code type} plus arbitrary
 * keys) and the variants only narrow the known fields. Java keeps that shape: every variant
 * carries the raw map so unknown provider keys survive a round trip, and {@link #toJsonMap()}
 * gives back exactly what was parsed.</p>
 */
public sealed interface MountPattern
        permits MountPattern.Rclone, MountPattern.Fuse, MountPattern.Mountpoint,
                MountPattern.S3Files, MountPattern.Unknown {

    String TYPE_RCLONE = "rclone";
    String TYPE_FUSE = "fuse";
    String TYPE_MOUNTPOINT = "mountpoint";
    String TYPE_S3_FILES = "s3files";

    /** The discriminator from the pattern object. */
    String type();

    /** The raw pattern object, including keys this interface does not name. */
    Map<String, Object> toJsonMap();

    /**
     * Parses a pattern object.
     *
     * @return {@code null} when {@code pattern} is {@code null}, so callers can pass an absent
     *     optional straight through
     * @throws IllegalArgumentException when the value is not a map or has no string {@code type}
     */
    static MountPattern parse(Object pattern) {
        if (pattern == null) return null;
        if (!(pattern instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    "Mount pattern must be an object, got " + pattern.getClass().getName());
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException(
                        "Mount pattern keys must be strings, got " + entry.getKey());
            }
            raw.put(key, entry.getValue());
        }
        Object type = raw.get("type");
        if (!(type instanceof String typeText) || typeText.isBlank()) {
            throw new IllegalArgumentException("Mount pattern requires a string type.");
        }
        return switch (typeText) {
            case TYPE_RCLONE -> Rclone.of(raw);
            case TYPE_FUSE -> Fuse.of(raw);
            case TYPE_MOUNTPOINT -> Mountpoint.of(raw);
            case TYPE_S3_FILES -> S3Files.of(raw);
            default -> new Unknown(typeText, raw);
        };
    }

    /** {@code type: 'rclone'}. */
    record Rclone(String mode, String remoteName, List<String> extraArgs, String configFilePath,
                  String remote, List<String> args, String nfsAddr, List<String> nfsMountOptions,
                  Map<String, Object> raw) implements MountPattern {

        public Rclone {
            extraArgs = copy(extraArgs);
            args = copy(args);
            nfsMountOptions = copy(nfsMountOptions);
            raw = copyRaw(raw);
        }

        static Rclone of(Map<String, Object> raw) {
            return new Rclone(text(raw, "mode"), text(raw, "remoteName"),
                    texts(raw, "extraArgs"), text(raw, "configFilePath"), text(raw, "remote"),
                    texts(raw, "args"), text(raw, "nfsAddr"), texts(raw, "nfsMountOptions"), raw);
        }

        @Override
        public String type() {
            return TYPE_RCLONE;
        }

        @Override
        public Map<String, Object> toJsonMap() {
            return copyRaw(raw);
        }
    }

    /** {@code type: 'fuse'}. */
    record Fuse(List<String> command, Boolean allowOther, String logType, String logLevel,
                String cacheType, String cachePath, Double cacheSizeMb,
                Double blockCacheBlockSizeMb, Double blockCacheDiskTimeoutSec,
                Double fileCacheTimeoutSec, Double fileCacheMaxSizeMb, Double attrCacheTimeoutSec,
                Double entryCacheTimeoutSec, Double negativeEntryCacheTimeoutSec,
                Map<String, Object> raw) implements MountPattern {

        public Fuse {
            command = copy(command);
            raw = copyRaw(raw);
        }

        static Fuse of(Map<String, Object> raw) {
            return new Fuse(texts(raw, "command"), flag(raw, "allowOther"), text(raw, "logType"),
                    text(raw, "logLevel"), text(raw, "cacheType"), text(raw, "cachePath"),
                    number(raw, "cacheSizeMb"), number(raw, "blockCacheBlockSizeMb"),
                    number(raw, "blockCacheDiskTimeoutSec"), number(raw, "fileCacheTimeoutSec"),
                    number(raw, "fileCacheMaxSizeMb"), number(raw, "attrCacheTimeoutSec"),
                    number(raw, "entryCacheTimeoutSec"), number(raw, "negativeEntryCacheTimeoutSec"),
                    raw);
        }

        @Override
        public String type() {
            return TYPE_FUSE;
        }

        @Override
        public Map<String, Object> toJsonMap() {
            return copyRaw(raw);
        }
    }

    /** {@code type: 'mountpoint'}. */
    record Mountpoint(Options options, Map<String, Object> raw) implements MountPattern {

        public Mountpoint {
            raw = copyRaw(raw);
        }

        /** The nested {@code options} object; absent options read as all-null. */
        public record Options(String prefix, String region, String endpointUrl) {
            static final Options EMPTY = new Options(null, null, null);

            static Options parse(Object value) {
                if (value == null) return EMPTY;
                if (!(value instanceof Map<?, ?> map)) {
                    throw new IllegalArgumentException(
                            "Mountpoint options must be an object, got "
                                    + value.getClass().getName());
                }
                Map<String, Object> record = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() instanceof String key) record.put(key, entry.getValue());
                }
                return new Options(text(record, "prefix"), text(record, "region"),
                        text(record, "endpointUrl"));
            }

            Map<String, Object> toJsonMap() {
                Map<String, Object> node = new LinkedHashMap<>();
                put(node, "prefix", prefix);
                put(node, "region", region);
                put(node, "endpointUrl", endpointUrl);
                return node;
            }
        }

        static Mountpoint of(Map<String, Object> raw) {
            return new Mountpoint(Options.parse(raw.get("options")), raw);
        }

        @Override
        public String type() {
            return TYPE_MOUNTPOINT;
        }

        @Override
        public Map<String, Object> toJsonMap() {
            return copyRaw(raw);
        }
    }

    /** {@code type: 's3files'}. */
    record S3Files(Options options, Map<String, Object> raw) implements MountPattern {

        public S3Files {
            raw = copyRaw(raw);
        }

        /**
         * The nested {@code options} object. {@code extraOptions} values are
         * {@code string | null} in TypeScript, so a null value is kept, not dropped.
         */
        public record Options(String mountTargetIp, String accessPoint, String region,
                              Map<String, String> extraOptions) {
            static final Options EMPTY = new Options(null, null, null, Map.of());

            public Options {
                extraOptions = extraOptions == null ? Map.of() : copyRaw(extraOptions);
            }

            static Options parse(Object value) {
                if (value == null) return EMPTY;
                if (!(value instanceof Map<?, ?> map)) {
                    throw new IllegalArgumentException(
                            "S3 files options must be an object, got "
                                    + value.getClass().getName());
                }
                Map<String, Object> record = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() instanceof String key) record.put(key, entry.getValue());
                }
                Map<String, String> extra = new LinkedHashMap<>();
                if (record.get("extraOptions") instanceof Map<?, ?> extras) {
                    for (Map.Entry<?, ?> entry : extras.entrySet()) {
                        if (!(entry.getKey() instanceof String key)) continue;
                        extra.put(key, entry.getValue() == null
                                ? null : String.valueOf(entry.getValue()));
                    }
                }
                return new Options(text(record, "mountTargetIp"), text(record, "accessPoint"),
                        text(record, "region"), extra);
            }

            Map<String, Object> toJsonMap() {
                Map<String, Object> node = new LinkedHashMap<>();
                put(node, "mountTargetIp", mountTargetIp);
                put(node, "accessPoint", accessPoint);
                put(node, "region", region);
                if (!extraOptions.isEmpty()) node.put("extraOptions", copyRaw(extraOptions));
                return node;
            }
        }

        static S3Files of(Map<String, Object> raw) {
            return new S3Files(Options.parse(raw.get("options")), raw);
        }

        @Override
        public String type() {
            return TYPE_S3_FILES;
        }

        @Override
        public Map<String, Object> toJsonMap() {
            return copyRaw(raw);
        }
    }

    /** A pattern whose {@code type} this library does not name; the raw object is preserved. */
    record Unknown(String type, Map<String, Object> raw) implements MountPattern {

        public Unknown {
            Objects.requireNonNull(type, "type");
            raw = copyRaw(raw);
        }

        @Override
        public Map<String, Object> toJsonMap() {
            return copyRaw(raw);
        }
    }

    private static String text(Map<String, Object> raw, String key) {
        Object value = raw.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Boolean flag(Map<String, Object> raw, String key) {
        return raw.get(key) instanceof Boolean value ? value : null;
    }

    private static Double number(Map<String, Object> raw, String key) {
        return raw.get(key) instanceof Number value ? value.doubleValue() : null;
    }

    /** Accepts a single string or a list of strings, as TypeScript's {@code string | string[]}. */
    private static List<String> texts(Map<String, Object> raw, String key) {
        Object value = raw.get(key);
        if (value == null) return null;
        if (value instanceof String single) return List.of(single);
        if (value instanceof List<?> list) {
            List<String> texts = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item != null) texts.add(String.valueOf(item));
            }
            return texts;
        }
        return null;
    }

    private static void put(Map<String, Object> node, String key, Object value) {
        if (value != null) node.put(key, value);
    }

    private static <V> List<V> copy(List<V> values) {
        return values == null ? null : List.copyOf(values);
    }

    @SuppressWarnings("unchecked")
    private static <V> Map<String, V> copyRaw(Map<String, V> raw) {
        if (raw == null) return Map.of();
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }
}
