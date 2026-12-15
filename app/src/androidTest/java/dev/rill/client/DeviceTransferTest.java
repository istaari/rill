package dev.rill.client;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.nio.file.Files;

@RunWith(AndroidJUnit4.class)
public class DeviceTransferTest {
    @Test public void nativeTransferAndRestart() throws Exception {
        java.io.File cache=InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        Loopback.run(Files.createTempDirectory(cache.toPath(),"rill-test-"));
    }
}
