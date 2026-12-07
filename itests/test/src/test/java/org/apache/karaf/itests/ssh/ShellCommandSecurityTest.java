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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ops4j.pax.exam.junit.PaxExam;
import org.ops4j.pax.exam.spi.reactors.ExamReactorStrategy;
import org.ops4j.pax.exam.spi.reactors.PerClass;

import static org.jline.keymap.KeyMap.ctrl;

/**
 * This test exercises the Shell Command ACL for the shell scope commands as defined in
 * /framework/src/main/resources/resources/etc/org.apache.karaf.command.acl.shell.cfg
 */
@RunWith(PaxExam.class)
@ExamReactorStrategy(PerClass.class)
public class ShellCommandSecurityTest extends SshCommandTestBase {
    private static int counter = 0;
        
    @Test
    public void testShellCommandSecurityViaSsh() throws Exception {
        String vieweruser = "view" + System.nanoTime() + "_" + counter++;

        addViewer(vieweruser);

        assertCommand(vieweruser, "shell:date", Result.OK);
        assertCommand(vieweruser, "shell:nano", Result.NOT_FOUND);
        assertCommand(vieweruser, "shell:exec", Result.NOT_FOUND);
        assertCommand(vieweruser, "shell:new", Result.NOT_FOUND);
        assertCommand(vieweruser, "shell:java", Result.NOT_FOUND);

        assertCommand("karaf", "shell:date", Result.OK);
        assertCommand("karaf", "shell:nano\n" + ctrl('X'), Result.OK);
        assertCommand("karaf", "shell:exec", Result.OK);
        assertCommand("karaf", "shell:new", Result.OK);
        assertCommand("karaf", "shell:java", Result.OK);
    }

    @Test
    public void testShellAliasPersistSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));
        String vieweruser = "view" + System.nanoTime() + "_" + counter++;
        // Note: the ACL regex matches against the whole argument list, so the alias definition
        // must not itself contain "-p" or it would coincidentally match the persist rule.
        String marker = "aclviewer" + System.nanoTime();
        String definition = "\"" + marker + " = { shell:date }\"";

        addViewer(vieweruser);

        // Without --persist, an alias only lives in the caller's own session: still open to viewer.
        assertCommand(vieweruser, "shell:alias " + definition, Result.OK);
        // --persist appends to etc/shell.init.script, which every new console session runs with
        // the roles of the user logging in: admin only, in every spelling the parser accepts.
        assertCommand(vieweruser, "shell:alias -p " + definition, Result.NO_CREDENTIALS);
        assertCommand(vieweruser, "shell:alias --persist " + definition, Result.NO_CREDENTIALS);
        assertCommand(vieweruser, "shell:alias --persist=true " + definition, Result.NO_CREDENTIALS);
        Path initScript = Paths.get(System.getProperty("karaf.etc"), "shell.init.script");
        Assert.assertFalse("A viewer must not be able to persist an alias in " + initScript,
                new String(Files.readAllBytes(initScript), StandardCharsets.UTF_8).contains(marker));

        // The admin role may persist aliases. Use --help so nothing is actually written to
        // etc/shell.init.script; this test only cares about the ACL decision.
        assertCommand("karaf", "shell:alias " + definition, Result.OK);
        assertCommand("karaf", "shell:alias -p --help", Result.OK);
    }
}
