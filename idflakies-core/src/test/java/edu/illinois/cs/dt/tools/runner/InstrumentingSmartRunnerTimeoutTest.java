package edu.illinois.cs.dt.tools.runner;

import edu.illinois.cs.dt.samples.ExampleHangingFixture;
import edu.illinois.cs.dt.tools.utility.PathManager;
import edu.illinois.cs.testrunner.configuration.Configuration;
import edu.illinois.cs.testrunner.data.framework.TestFramework;
import edu.illinois.cs.testrunner.data.results.Result;
import edu.illinois.cs.testrunner.data.results.TestRunResult;
import edu.illinois.cs.testrunner.execution.Executor;
import edu.illinois.cs.testrunner.runner.SmartRunner;
import edu.illinois.cs.testrunner.runner.TestInfoStore;

import org.junit.BeforeClass;
import org.junit.Test;
import scala.util.Try;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

// Regression tests for issue #64: a single stuck test must not hang a run forever.
public class InstrumentingSmartRunnerTimeoutTest {
    private static final String HANGING_TEST = "edu.illinois.cs.dt.samples.ExampleHangingFixture.hangsForever";
    private static final String PASSING_TEST = "edu.illinois.cs.dt.samples.ExampleHangingFixture.passesQuickly";

    // InstrumentingSmartRunner writes successful run results through PathManager, which the
    // Maven plugin normally initializes; point every path at a temporary directory instead.
    private static class TestPathManager extends PathManager {
        private final Path base = Paths.get(System.getProperty("java.io.tmpdir")).resolve("idflakies-runner-test");

        @Override
        protected Path detectionResultsInstance() {
            return base;
        }

        @Override
        protected Path detectionFileInstance() {
            return base;
        }

        @Override
        protected Path pathWithRoundInstance(final Path path, final String testName, final int round) {
            return base.resolve(path);
        }

        @Override
        protected Path detectionRoundPathInstance(final String name, final int round) {
            return base;
        }

        @Override
        protected Path filterPathInstance(final String detectorType, final String filterType, final int absoluteRound) {
            return base;
        }

        @Override
        protected Path originalOrderPathInstance() {
            return base.resolve("original-order");
        }

        @Override
        protected Path selectedTestPathInstance() {
            return base.resolve("selected-tests");
        }

        @Override
        protected Path timePathInstance() {
            return base.resolve("time");
        }

        @Override
        protected Path errorPathInstance() {
            return base.resolve("error");
        }

        @Override
        protected Path originalResultsLogInstance() {
            return base.resolve("original-results");
        }

        @Override
        protected Path testLogInstance() {
            return base.resolve("test-log");
        }

        @Override
        protected Path testTimeLogInstance() {
            return base.resolve("test-time-log");
        }

        @Override
        protected Path parentPath() {
            return base;
        }

        @Override
        protected Path parentPath(final Path relative) {
            return base.resolve(relative);
        }

        @Override
        protected Path cachePathInstance() {
            return base.resolve("cache");
        }

        @Override
        protected Path startsPathInstance() {
            return base.resolve("starts");
        }

        @Override
        protected Path ekstaziPathInstance() {
            return base.resolve("ekstazi");
        }

        @Override
        protected Path pathInstance(final Path relative) {
            return base.resolve(relative);
        }

        @Override
        protected Path modulePathInstance() {
            return base;
        }

        @Override
        protected Path minimizedPathInstance() {
            return base.resolve("minimized");
        }

        @Override
        protected Path minimizedPathInstance(final Path relative) {
            return base.resolve("minimized").resolve(relative);
        }

        @Override
        protected Path minimizedPathInstance(final String dependentTest, final String hash, final Result expected) {
            return base.resolve("minimized");
        }

        @Override
        protected Path fixerPathInstance() {
            return base.resolve("fixer");
        }

        @Override
        protected Path fixerPathInstance(final Path relative) {
            return base.resolve("fixer").resolve(relative);
        }

        @Override
        protected Path fixerPathInstance(final String dependentTest) {
            return base.resolve("fixer");
        }

        @Override
        protected Path compiledPathInstance(final Path sourcePath) {
            return base.resolve(sourcePath);
        }
    }

    @BeforeClass
    public static void setUpPathManager() throws IOException {
        final TestPathManager pathManager = new TestPathManager();
        Files.createDirectories(pathManager.base);
        PathManager.setInstance(pathManager);
    }

    private static String codeSource(final Class<?> clz) throws Exception {
        return new File(clz.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath();
    }

    // The runner forks a JVM to run the tests, so it needs an explicit classpath
    // containing the fixture, the test runner, and their dependencies.
    private static String forkClasspath() throws Exception {
        final List<String> parts = new ArrayList<>();
        parts.add(codeSource(ExampleHangingFixture.class));
        parts.add(codeSource(InstrumentingSmartRunner.class));
        parts.add(codeSource(Executor.class));
        parts.add(codeSource(TestFramework.class));
        parts.add(codeSource(scala.Option.class));
        parts.add(codeSource(org.junit.Test.class));
        parts.add(codeSource(org.hamcrest.CoreMatchers.class));
        parts.add(codeSource(com.google.gson.Gson.class));
        return String.join(File.pathSeparator, parts);
    }

    private static InstrumentingSmartRunner makeRunner() throws Exception {
        Configuration.config().properties().setProperty("testplugin.classpath", "");
        final SmartRunner smartRunner = new SmartRunner(TestFramework.junitTestFramework(), new TestInfoStore(),
                forkClasspath(), new HashMap<String, String>(), Files.createTempDirectory("runner-timeout-test"));
        return InstrumentingSmartRunner.fromRunner(smartRunner, new File("."));
    }

    private static void setProperty(final String key, final String value) {
        Configuration.config().properties().setProperty(key, value);
    }

    // Without the cap, SmartRunner's computed timeout for previously unseen tests is over
    // 24 hours (a flat 6-hour expected time, multiplied by 4, plus 2 seconds per test), so
    // this run would hang (issue #64). With dt.runner.timeout set, the run is abandoned
    // shortly after the timeout expires; a timed-out run surfaces as a failure caused by
    // IllegalThreadStateException, because ExecutionInfo returns the still-running forked
    // JVM and Runner calls exitValue() on it.
    @Test(timeout = 120000)
    public void runLevelTimeoutBoundsHangingRun() throws Exception {
        setProperty("dt.runner.timeout", "5");

        final InstrumentingSmartRunner runner = makeRunner();
        final long start = System.currentTimeMillis();
        final Try<TestRunResult> result = runner.runList(Arrays.asList(HANGING_TEST));
        final long elapsed = System.currentTimeMillis() - start;

        assertTrue("run of a hanging test should be bounded by dt.runner.timeout, took " + elapsed + " ms",
                elapsed < 60000);
        assertTrue("run of a hanging test should fail once the timeout expires", result.isFailure());
        assertTrue("timed-out run should surface as IllegalThreadStateException, got: " + result.failed().get(),
                result.failed().get() instanceof IllegalThreadStateException);
    }

    // A run containing a hanging test is bounded as a whole, even if other tests in the
    // same order would have passed on their own.
    @Test(timeout = 120000)
    public void runLevelTimeoutBoundsMixedOrder() throws Exception {
        setProperty("dt.runner.timeout", "5");

        final InstrumentingSmartRunner runner = makeRunner();
        final long start = System.currentTimeMillis();
        final Try<TestRunResult> result = runner.runList(Arrays.asList(PASSING_TEST, HANGING_TEST));
        final long elapsed = System.currentTimeMillis() - start;

        assertTrue("run containing a hanging test should be bounded by dt.runner.timeout, took " + elapsed + " ms",
                elapsed < 60000);
        assertTrue("run containing a hanging test should fail once the timeout expires", result.isFailure());
    }

    // A normal run that finishes well within the timeout is unaffected by the cap.
    @Test(timeout = 120000)
    public void normalRunUnaffectedByTimeoutCap() throws Exception {
        setProperty("dt.runner.timeout", "300");

        final InstrumentingSmartRunner runner = makeRunner();
        final Try<TestRunResult> result = runner.runList(Arrays.asList(PASSING_TEST));

        if (result.isFailure()) {
            fail("normal run should succeed: " + result.failed().get());
        }
        assertEquals(Result.PASS, result.get().results().get(PASSING_TEST).result());
    }
}
