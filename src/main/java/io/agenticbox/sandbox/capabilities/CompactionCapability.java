package io.agenticbox.sandbox.capabilities;

import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compaction capability, mirroring {@code CompactionCapability} in
 * {@code src/sandbox/capabilities/compaction.ts}.
 *
 * <p>Two behaviours:</p>
 * <ul>
 *   <li>{@link #samplingParams(Map)} asks the runtime to compact once the conversation crosses the
 *       policy threshold, and contributes nothing for models whose transport cannot carry Responses
 *       compaction (Chat Completions).</li>
 *   <li>{@link #processContext(List)} drops everything before the most recent compaction item, so a
 *       resumed conversation starts from the compacted summary.</li>
 * </ul>
 */
public class CompactionCapability extends Capability {

    /** The capability type string. */
    public static final String TYPE = "compaction";

    /** The sampling-parameter key this capability contributes. */
    public static final String CONTEXT_MANAGEMENT_KEY = "context_management";

    private final CompactionPolicy policy;

    public CompactionCapability() {
        this(new DynamicCompactionPolicy());
    }

    public CompactionCapability(CompactionPolicy policy) {
        this.policy = policy == null ? new DynamicCompactionPolicy() : policy;
    }

    /** Factory mirroring {@code compaction(args)}. */
    public static CompactionCapability compaction() {
        return new CompactionCapability();
    }

    /** Factory mirroring {@code compaction({policy})}. */
    public static CompactionCapability compaction(CompactionPolicy policy) {
        return new CompactionCapability(policy);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** The threshold policy in use. */
    public CompactionPolicy policy() {
        return policy;
    }

    @Override
    public Capability copy() {
        return new CompactionCapability(policy);
    }

    @Override
    public Map<String, Object> samplingParams(Map<String, Object> input) {
        Map<String, Object> params = input == null ? Map.of() : input;
        Object modelInstance = params.containsKey("modelInstance")
                ? params.get("modelInstance")
                : modelInstance();
        if (modelInstance != null && !Transport.supportsResponsesCompactionTransport(modelInstance)) {
            return Map.of();
        }
        String model = params.get("model") instanceof String text ? text : null;
        Map<String, Object> management = new LinkedHashMap<>();
        management.put("type", "compaction");
        management.put("compact_threshold", policy.compactThreshold(model));
        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put(CONTEXT_MANAGEMENT_KEY, List.of(management));
        return overrides;
    }

    @Override
    public List<Object> processContext(List<Object> context) {
        List<Object> items = context == null ? List.of() : context;
        int lastCompactionIndex = -1;
        for (int index = 0; index < items.size(); index++) {
            if (isCompactionItem(items.get(index))) {
                lastCompactionIndex = index;
            }
        }
        if (lastCompactionIndex < 0) {
            return items;
        }
        return new ArrayList<>(items.subList(lastCompactionIndex, items.size()));
    }

    /** True for a compaction item, whether it is typed or still a plain JSON record. */
    static boolean isCompactionItem(Object item) {
        if (item instanceof ModelItem modelItem) {
            return TYPE.equals(modelItem.type());
        }
        if (item instanceof Map<?, ?> record) {
            return TYPE.equals(record.get("type"));
        }
        return false;
    }
}

