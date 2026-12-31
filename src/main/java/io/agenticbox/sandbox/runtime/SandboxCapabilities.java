package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.capabilities.MemoryCapability;
import java.util.List;

/** Bridges a {@link Capability} to the runtime's {@link SandboxCapability} view. */
public final class SandboxCapabilities {

    private SandboxCapabilities() {
    }

    /** Wraps {@code capability} so the runtime can rewrite input and spot the memory capability. */
    public static SandboxCapability of(Capability capability) {
        if (capability == null) {
            throw new IllegalArgumentException("sandbox capability must not be null");
        }
        return new CapabilityAdapter(capability);
    }

    /** Wraps every entry, preserving order. */
    public static List<SandboxCapability> ofAll(List<? extends Capability> capabilities) {
        if (capabilities == null || capabilities.isEmpty()) {
            return List.of();
        }
        return capabilities.stream().map(SandboxCapabilities::of).toList();
    }

    private record CapabilityAdapter(Capability delegate) implements SandboxCapability {

        @Override
        public <T> List<T> processContext(List<T> input) {
            List<Object> raw = input == null ? List.of() : List.copyOf(input);
            List<Object> processed = delegate.processContext(raw);
            @SuppressWarnings("unchecked")
            List<T> result = (List<T>) processed;
            return result;
        }

        @Override
        public boolean isMemory() {
            return MemoryCapability.isMemoryCapability(delegate);
        }

        @Override
        public Capability capability() {
            return delegate;
        }
    }
}
