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

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

/**
 * This test exercises the Shell Command ACL for the feature scope commands as defined in
 * /framework/src/main/resources/resources/etc/org.apache.karaf.command.acl.feature.cfg
 */
public class FeatureSshCommandSecurityTest extends SshCommandTestBase {
    
    
    
    @Test
    public void testFeatureCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));

        String vieweruser = "viewer" + System.nanoTime() + "_features";
        String feature = "wrapper";

        addViewer(vieweruser);

        // Ensure wrapper feature is not installed before starting the test
        assertCommand("karaf", "feature:uninstall -r " + feature, Result.OK);

        String r = assertCommand(vieweruser, "feature:list -i --no-format", Result.OK);
        Assert.assertFalse("Precondition failed, this test uses the " + feature + " subsystem to test features with...",
                r.contains(feature));

        assertCommand(vieweruser, "feature:install -r " + feature, Result.NOT_FOUND);
        String r2 = assertCommand("karaf", "feature:list -i --no-format", Result.OK);
        Assert.assertFalse(feature + " features should not have been installed, as viewer doesn't have credentials",
                r2.contains(feature));

        assertCommand("karaf", "feature:install -r " + feature, Result.OK);
        String r3 = assertCommand(vieweruser, "feature:list -i --no-format", Result.OK);
        Assert.assertTrue(feature + " feature should have been installed by 'karaf' user",
                r3.contains(feature));

        assertCommand(vieweruser, "feature:uninstall -r " + feature, Result.NOT_FOUND);
        String r4 = assertCommand("karaf", "feature:list -i --no-format", Result.OK);
        Assert.assertTrue(feature + " feature should still be there, as viewer doesn't have credentials",
                r4.contains(feature));

        assertCommand("karaf", "feature:uninstall -r " + feature, Result.OK);
        String r5 = assertCommand(vieweruser, "feature:list -i --no-format", Result.OK);
        Assert.assertFalse(feature + " feature should have been uninstalled",
                r5.contains(feature));
    }

    @Test
    public void testFeatureRepoCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));

        String vieweruser = "viewer" + System.nanoTime() + "_repos";
        // Deliberately non-existent so repo-add/repo-remove never actually add, install, remove
        // or uninstall anything; this test only cares about the ACL decision, not the outcome of
        // the underlying operation (same approach as bundle:refresh -f 999 in BundleSshCommandSecurityTest).
        // Note: the ACL regex matches against the whole argument list, so this URL must not
        // itself contain "-u" or it would coincidentally match the option-specific repo-remove rule.
        String bogusUrl = "file:///nonexistent/karaf-test-repo-features.xml";

        addViewer(vieweruser);

        // repo-add is admin-only, with or without -i: a repository can redefine an installed
        // feature (same name and version), and the next provisioning then installs and starts the
        // bundles of that definition. As a plain name-only ACL rule (repo-add = admin), the command
        // guard hides it from the viewer, so the denial surfaces as "Command not found".
        assertCommand(vieweruser, "feature:repo-add " + bogusUrl, Result.NOT_FOUND);
        assertCommand(vieweruser, "feature:repo-add -i " + bogusUrl, Result.NOT_FOUND);

        // repo-remove without options stays open to the viewer role; only -u (which uninstalls
        // every feature in the repository) requires admin.
        assertCommand("karaf", "feature:repo-add " + bogusUrl, Result.OK);
        assertCommand(vieweruser, "feature:repo-remove -u " + bogusUrl, Result.NO_CREDENTIALS);
        assertCommand(vieweruser, "feature:repo-remove " + bogusUrl, Result.OK);

        assertCommand("karaf", "feature:repo-add -i " + bogusUrl, Result.OK);
        assertCommand("karaf", "feature:repo-remove -u " + bogusUrl, Result.OK);
    }

    @Test
    public void testFeatureRequirementCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));

        String vieweruser = "viewer" + System.nanoTime() + "_requirements";

        addViewer(vieweruser);

        // feature:requirement-add adds a provisioning requirement that the resolver installs and
        // starts exactly like feature:install -- a "bundle:<uri>" requirement downloads and starts
        // an arbitrary bundle. feature:requirement-remove is the uninstall equivalent. Both must be
        // admin-only, like install/uninstall, so a viewer cannot bypass those ACLs. As plain
        // name-only ACL rules (requirement-add = admin), the command guard hides them from the
        // viewer, so the denial surfaces as "Command not found", same as feature:install.
        assertCommand(vieweruser, "feature:requirement-add bundle:mvn:org.example/evil/1.0", Result.NOT_FOUND);
        assertCommand(vieweruser, "feature:requirement-remove bundle:mvn:org.example/evil/1.0", Result.NOT_FOUND);

        // The admin role may run them. Use -t (simulate) with a non-existent requirement so nothing
        // is actually downloaded, installed or persisted; this test only cares about the ACL decision.
        assertCommand("karaf", "feature:requirement-add -t feature:karaf-test-nonexistent-requirement", Result.OK);
        assertCommand("karaf", "feature:requirement-remove -t feature:karaf-test-nonexistent-requirement", Result.OK);
    }

    @Test
    public void testFeatureRefreshCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));

        String vieweruser = "viewer" + System.nanoTime() + "_refresh";

        addViewer(vieweruser);

        // feature:refresh reloads the features repositories and reprovisions the current
        // requirements against the reloaded definitions, so it installs and starts the bundles of
        // any installed feature that a repository now redefines (same name and version). It must be
        // admin-only, like install. As a plain name-only ACL rule (refresh = admin), the command
        // guard hides it from the viewer, so the denial surfaces as "Command not found".
        assertCommand(vieweruser, "feature:refresh", Result.NOT_FOUND);

        // The admin role may run it. Use -t (simulate) so nothing is actually reprovisioned;
        // this test only cares about the ACL decision.
        assertCommand("karaf", "feature:refresh -t", Result.OK);
    }

    @Test
    public void testFeatureExportBundlesCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows
        Assume.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"));

        String vieweruser = "viewer" + System.nanoTime() + "_export";
        addViewer(vieweruser);
        // feature:export-bundles writes the bundles of a feature into a directory chosen by the
        // caller, which includes the Karaf installation (for instance the deploy folder): it must be
        // admin-only, like feature:install. As a plain name-only ACL rule, the command guard hides it
        // from the viewer, so the denial surfaces as "Command not found".
        assertCommand(vieweruser, "feature:export-bundles wrapper data/tmp/export-bundles-acl-test", Result.NOT_FOUND);
        // The admin role may run it. Use --help so nothing is exported; this test only cares about
        // the ACL decision.
        assertCommand("karaf", "feature:export-bundles --help", Result.OK);
    }
}
