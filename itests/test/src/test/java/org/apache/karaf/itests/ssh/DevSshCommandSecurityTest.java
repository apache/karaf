/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.karaf.itests.ssh;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ops4j.pax.exam.junit.PaxExam;
import org.ops4j.pax.exam.spi.reactors.ExamReactorStrategy;
import org.ops4j.pax.exam.spi.reactors.PerClass;

/**
 * This test exercises the Shell Command ACL for the dev scope commands as defined in
 * etc/org.apache.karaf.command.acl.dev.cfg (provided by the diagnostic feature).
 */
@RunWith(PaxExam.class)
@ExamReactorStrategy(PerClass.class)
public class DevSshCommandSecurityTest extends SshCommandTestBase {

    @Test
    public void testDevCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));

        String vieweruser = "viewer" + System.nanoTime() + "_dev";
        addViewer(vieweruser);
        // dev:dump-create writes a zip archive (or a directory) at a path chosen by the caller,
        // replacing any existing file, and includes a heap dump of the JVM by default: it must be
        // admin-only. As a plain name-only ACL rule, the command guard hides it from the viewer, so
        // the denial surfaces as "Command not found".
        assertCommand(vieweruser, "dev:dump-create data/tmp/dump-acl-test.zip", Result.NOT_FOUND);
        // The admin role may run it. Use --help so no dump is created; this test only cares about
        // the ACL decision.
        assertCommand("karaf", "dev:dump-create --help", Result.OK);
    }
}
