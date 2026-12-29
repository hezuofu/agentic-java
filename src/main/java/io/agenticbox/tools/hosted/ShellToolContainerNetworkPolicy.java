package io.agenticbox.tools.hosted;

import java.util.List;

/**
 * Network policy for a container shell environment, mirroring
 * {@code ShellToolContainerNetworkPolicy} in src/tool.ts.
 */
public sealed interface ShellToolContainerNetworkPolicy {
    record Allowlist(List<String> allowedDomains,
                     List<ShellToolContainerNetworkPolicyDomainSecret> domainSecrets) implements ShellToolContainerNetworkPolicy {
        public Allowlist {
            allowedDomains = allowedDomains == null ? List.of() : List.copyOf(allowedDomains);
            domainSecrets = domainSecrets == null ? List.of() : List.copyOf(domainSecrets);
        }
        public Allowlist(List<String> allowedDomains) {
            this(allowedDomains, List.of());
        }
    }

    record Disabled() implements ShellToolContainerNetworkPolicy {}
}
