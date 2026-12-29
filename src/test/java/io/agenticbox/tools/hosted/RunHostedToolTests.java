package io.agenticbox.tools.hosted;

import java.io.PrintWriter;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

/**
 * Manual JUnit launcher for the hosted-tool tests (used because Maven must not
 * be invoked concurrently with the shared target directory). Not part of the
 * normal test suite.
 */
public final class RunHostedToolTests {
    private RunHostedToolTests() {}

    public static void main(String[] args) {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(
                        DiscoverySelectors.selectClass(ComputerActionTest.class),
                        DiscoverySelectors.selectClass(ApplyPatchOperationTest.class),
                        DiscoverySelectors.selectClass(ShellProtocolTest.class),
                        DiscoverySelectors.selectClass(HostedPathsTest.class),
                        DiscoverySelectors.selectClass(LocalEditorTest.class),
                        DiscoverySelectors.selectClass(LocalShellRunnerTest.class),
                        DiscoverySelectors.selectClass(ToolBuildersTest.class))
                .build();
        Launcher launcher = LauncherFactory.create();
        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        launcher.execute(request, listener);
        TestExecutionSummary summary = listener.getSummary();
        summary.printTo(new PrintWriter(System.out));
        summary.printFailuresTo(new PrintWriter(System.out));
        System.out.println("TESTS RUN: " + summary.getTestsStartedCount()
                + " FAILURES: " + summary.getTotalFailureCount());
        if (summary.getTotalFailureCount() > 0) {
            System.exit(1);
        }
    }
}
