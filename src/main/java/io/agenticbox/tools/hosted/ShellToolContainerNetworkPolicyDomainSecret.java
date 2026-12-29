package io.agenticbox.tools.hosted;

import java.util.Objects;

/**
 * A domain secret for a container network policy, mirroring
 * {@code ShellToolContainerNetworkPolicyDomainSecret} in src/tool.ts.
 */
public record ShellToolContainerNetworkPolicyDomainSecret(String domain, String name, String value) {
    public ShellToolContainerNetworkPolicyDomainSecret {
        domain = Objects.requireNonNull(domain, "domain");
        name = Objects.requireNonNull(name, "name");
        value = Objects.requireNonNull(value, "value");
    }
}
