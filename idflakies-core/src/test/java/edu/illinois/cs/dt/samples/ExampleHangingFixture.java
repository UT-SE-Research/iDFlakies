package edu.illinois.cs.dt.samples;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

// NOTE: These tests are only to be used for testing by other classes, and should not be run directly.
//       The class name intentionally does not match Surefire's test inclusion patterns.
public class ExampleHangingFixture {

    @Test
    public void hangsForever() throws Exception {
        Thread.sleep(Long.MAX_VALUE);
    }

    @Test
    public void passesQuickly() {
        assertTrue(true);
    }
}
