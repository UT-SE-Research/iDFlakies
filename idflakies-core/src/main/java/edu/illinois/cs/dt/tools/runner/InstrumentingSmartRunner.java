package edu.illinois.cs.dt.tools.runner;

import edu.illinois.cs.dt.tools.utility.Level;
import edu.illinois.cs.dt.tools.utility.Logger;
import edu.illinois.cs.testrunner.configuration.Configuration;
import edu.illinois.cs.testrunner.data.framework.TestFramework;
import edu.illinois.cs.testrunner.data.results.TestRunResult;
import edu.illinois.cs.testrunner.runner.Runner;
import edu.illinois.cs.testrunner.runner.SmartRunner;
import edu.illinois.cs.testrunner.runner.TestInfoStore;
import edu.illinois.cs.testrunner.util.ExecutionInfo;
import edu.illinois.cs.testrunner.util.ExecutionInfoBuilder;
import edu.illinois.cs.testrunner.util.TempFiles;

import scala.collection.immutable.Stream;
import scala.util.Failure;
import scala.util.Try;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class InstrumentingSmartRunner extends SmartRunner {
    // Maximum number of seconds a single run (one test order in one forked JVM) may take.
    // SmartRunner computes its timeout from past runs and uses a flat 6-hour expected time,
    // multiplied by 4 and with 2 extra seconds per test, whenever any test in the order has
    // not been seen before. On a large suite that exceeds 24 hours for one run, so a single
    // stuck test hangs the whole detection (issue #64). This cap keeps every run bounded;
    // set dt.runner.timeout to a non-positive value to disable the cap.
    public static final String MAX_RUN_TIMEOUT_PROPERTY = "dt.runner.timeout";
    public static final int DEFAULT_MAX_RUN_TIMEOUT = 6 * 3600;

    private Path outputPath;
    private File baseDir;

    private InstrumentingSmartRunner(final TestFramework testFramework, final TestInfoStore infoStore,
            final String cp, final Map<String, String> env,
            final File baseDir, final Path outputPath) {
        super(testFramework, infoStore, cp, env, outputPath);
        this.baseDir = baseDir;
    }

    public static InstrumentingSmartRunner fromRunner(final Runner runner, final File baseDir) {
        if (runner instanceof SmartRunner) {
            return new InstrumentingSmartRunner(runner.framework(), ((SmartRunner) runner).info(),
                                                runner.classpath(), runner.environment(), baseDir, runner.outputPath());
        } else {
            return new InstrumentingSmartRunner(runner.framework(), new TestInfoStore(),
                                                runner.classpath(), runner.environment(), baseDir, runner.outputPath());
        }
    }

    @Override
    public ExecutionInfo execution(final Stream<String> testOrder, final ExecutionInfoBuilder executionInfoBuilder) {
        final ExecutionInfoBuilder builder;
        if (outputPath != null) {
            builder = executionInfoBuilder.outputPath(outputPath);
        } else {
            builder = executionInfoBuilder;
        }

        final long maxTimeout = Configuration.config().getProperty(MAX_RUN_TIMEOUT_PROPERTY, DEFAULT_MAX_RUN_TIMEOUT);
        final long smartTimeout = timeoutFor(testOrder);
        if (maxTimeout > 0 && smartTimeout > maxTimeout) {
            Logger.getGlobal().log(Level.INFO, "TIMEOUT_CAPPED: SmartRunner timeout of " + smartTimeout
                    + " seconds exceeds " + MAX_RUN_TIMEOUT_PROPERTY + " of " + maxTimeout
                    + " seconds; using " + maxTimeout + " seconds");
            return builder.timeout(maxTimeout, TimeUnit.SECONDS).build();
        }

        return super.execution(testOrder, builder);
    }

    @Override
    public Try<TestRunResult> runWithCp(final String cp, final Stream<String> testOrder) {
        // Save stdout,stderr, and run result to a file
        final Try<Try<TestRunResult>> result = TempFiles.withTempFile(outputPath -> {
            try {
                writeTo(outputPath);

                final Try<TestRunResult> testRunResultTry = super.runWithCp(cp, testOrder);

                if (testRunResultTry.isSuccess()) {
                    RunnerPathManager.outputResult(outputPath, testRunResultTry.get());
                }

                return testRunResultTry;
            } catch (Exception ex) {
                return new Failure<>(ex);
            }
        });

        final Try<TestRunResult> runResult = result.get();

        if (runResult.isFailure() && runResult.failed().get() instanceof IllegalThreadStateException) {
            // ExecutionInfo does not kill the forked JVM when its timeout expires; it returns
            // the still-running process, and Runner then fails with IllegalThreadStateException
            // from calling exitValue() on it. That is how a timed-out run surfaces here (the
            // same convention TestMinimizer relies on), so log it as a timeout instead of
            // letting it look like an unexplained crash.
            Logger.getGlobal().log(Level.INFO, "TIMEOUT: run did not finish within the timeout and was abandoned; "
                    + "tests in the run: " + String.join(", ", scala.collection.JavaConverters.seqAsJavaList(testOrder)));
        }

        return runResult;
    }

    private void writeTo(final Path outputPath) {
        this.outputPath = outputPath;
    }
}
