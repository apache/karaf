/*
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 *  under the License.
 */
package org.apache.karaf.jaas.modules.ldap;

import static org.apache.karaf.jaas.modules.PrincipalHelper.names;
import static org.apache.karaf.jaas.modules.ldap.LdapPropsUpdater.ldapProps;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThat;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;

import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.BasicAttribute;
import javax.naming.directory.BasicAttributes;
import javax.naming.directory.DirContext;
import javax.security.auth.Subject;
import javax.security.auth.callback.CallbackHandler;

import org.apache.directory.server.annotations.CreateLdapServer;
import org.apache.directory.server.annotations.CreateTransport;
import org.apache.directory.server.core.annotations.ApplyLdifFiles;
import org.apache.directory.server.core.annotations.CreateDS;
import org.apache.directory.server.core.annotations.CreatePartition;
import org.apache.directory.server.core.integ.AbstractLdapTestUnit;
import org.apache.directory.server.core.integ.FrameworkRunner;
import org.apache.felix.utils.properties.Properties;
import org.apache.karaf.jaas.boot.principal.RolePrincipal;
import org.apache.karaf.jaas.boot.principal.UserPrincipal;
import org.apache.karaf.jaas.modules.NamePasswordCallbackHandler;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(FrameworkRunner.class)
@CreateLdapServer(transports = {@CreateTransport(protocol = "LDAP")})
@CreateDS(name = "LdapLoginModuleTest-class",
        partitions = {@CreatePartition(name = "example", suffix = "dc=example,dc=com")})
@ApplyLdifFiles(
        "org/apache/karaf/jaas/modules/ldap/example.com.ldif"
)
public class LdapCacheTest extends AbstractLdapTestUnit {

    private static final long CACHE_CLEAR_TIMEOUT_MS = 30_000;

    @Before
    public void updatePort() throws Exception {
        ldapProps("org/apache/karaf/jaas/modules/ldap/ldap.properties", 
                  LdapLoginModuleTest::replacePort);
    }

    @After
    public void tearDown() {
        LDAPCache.clear();
    }

    @Test
    public void testAdminLogin() throws Exception {
        Properties options = ldapLoginModuleOptions();
        validateMetrics(LDAPCache.getCache(new LDAPOptions(options)), 0, 0, 0, 0, 0, 0, 0);

        LDAPLoginModule module = new LDAPLoginModule();
        CallbackHandler cb = new NamePasswordCallbackHandler("admin", "admin123");
        Subject subject = new Subject();
        module.initialize(subject, cb, null, options);

        assertEquals("Precondition", 0, subject.getPrincipals().size());
        assertTrue(module.login());
        assertTrue(module.commit());

        assertEquals(2, subject.getPrincipals().size());

        assertThat(names(subject.getPrincipals(UserPrincipal.class)), containsInAnyOrder("admin"));
        assertThat(names(subject.getPrincipals(RolePrincipal.class)), containsInAnyOrder("admin"));

        assertTrue(module.logout());
        assertEquals("Principals should be gone as the user has logged out", 0, subject.getPrincipals().size());

        try(LDAPCache ldapCache = LDAPCache.getCache(new LDAPOptions(options))) {
            // Cache clear is called on dirContext open (correctly)
            validateMetrics(ldapCache, 0, 1, 0, 1, 0, 0, 1);

            DirContext context = ldapCache.open();
            long clearCacheCount = ldapCache.getClearCacheCount();
            addUserToGroup(context, "cn=admin,ou=people,dc=example,dc=com", "another");
            // The cache is cleared asynchronously, when the naming event for the group
            // add above is received: wait for it, otherwise the login below can still
            // get the cached roles.
            waitForCacheClear(ldapCache, clearCacheCount);

            for(int i=0; i < 10; i++) {
                module = new LDAPLoginModule();
                subject = new Subject();
                module.initialize(subject, cb, null, options);
                assertEquals("Precondition", 0, subject.getPrincipals().size());
                assertTrue(module.login());
                assertTrue(module.commit());
                assertEquals("Postcondition", 3, subject.getPrincipals().size());

                if(i == 0) {
                    // Cache is cleared when naming event detects change to the tree
                    // due to group add above
                    validateMetrics(ldapCache, 0, 2, 0, 2, 0, 0, 2);
                } else {
                    validateMetrics(ldapCache, i, 2, i, 2, 0, 0, 2);
                }
            }
        }
    }

    @Test
    public void testUserFilterInjectionDoesNotWidenSearch() throws Exception {
        // "*" would widen (uid=%u) to (uid=*), matching any existing user, unless
        // the substituted value is properly filter-escaped (CWE-90).
        Properties options = ldapLoginModuleOptions();
        LDAPCache cache = LDAPCache.getCache(new LDAPOptions(options));
        assertNull(cache.getUserDnAndNamespace("*"));
    }

    @Test
    public void testBackingEngineUserFilterInjectionDoesNotWidenSearch() throws Exception {
        Properties options = ldapLoginModuleOptions();
        LDAPBackingEngine engine = new LDAPBackingEngine(options);
        assertNull(engine.lookupUser("*"));
    }

    @Test
    public void testLDAPCacheHashCode() throws Exception {
        Properties options = ldapLoginModuleOptions();
        LDAPCache cache1 = LDAPCache.getCache(new LDAPOptions(options));
        LDAPCache cache2 = LDAPCache.getCache(new LDAPOptions(options));
        assertEquals(cache1, cache2);
        assertEquals(Integer.valueOf(cache1.hashCode()), Integer.valueOf(cache2.hashCode()));

        // Validate instance handling is correct
        cache1.clearCache();
        assertEquals(Long.valueOf(1), Long.valueOf(cache2.getClearCacheCount()));
    }

    private static void addUserToGroup(DirContext context, String userCn, String group) throws NamingException {
        Attributes entry = new BasicAttributes();
        entry.put(new BasicAttribute("cn", group));
        Attribute oc = new BasicAttribute("objectClass");
        oc.add("top");
        oc.add("groupOfNames");
        entry.put(oc);
        Attribute mb = new BasicAttribute("member");
        mb.add(userCn);
        entry.put(mb);
        context.createSubcontext("cn=" + group +",ou=groups,dc=example,dc=com", entry);
    }

    private static void waitForCacheClear(LDAPCache ldapCache, long clearCacheCount) throws InterruptedException {
        long deadline = System.currentTimeMillis() + CACHE_CLEAR_TIMEOUT_MS;
        while (ldapCache.getClearCacheCount() == clearCacheCount) {
            if (System.currentTimeMillis() > deadline) {
                fail("LDAP cache not cleared " + CACHE_CLEAR_TIMEOUT_MS + " ms after the directory change");
            }
            Thread.sleep(10);
        }
    }

    protected Properties ldapLoginModuleOptions() throws IOException {
        String basedir = System.getProperty("basedir");
        if (basedir == null) {
            basedir = new File(".").getCanonicalPath();
        }
        File file = new File(basedir + "/target/test-classes/org/apache/karaf/jaas/modules/ldap/ldap.properties");
        return new Properties(file);
    }

    protected void validateMetrics(LDAPCache ldapCache, long userDNCacheHit, long userDNCacheMiss, long userRoleCacheHit, long userRoleCacheMiss, long userPubkeyCacheHit, long userPubkeyCacheMiss, long clearCache) {
	    assertEquals(Long.valueOf(userDNCacheHit), Long.valueOf(ldapCache.getUserDNCacheHitCount()));
	    assertEquals(Long.valueOf(userDNCacheMiss), Long.valueOf(ldapCache.getUserDNCacheMissCount()));
	    assertEquals(Long.valueOf(userRoleCacheHit), Long.valueOf(ldapCache.getUserRolesCacheHitCount()));
	    assertEquals(Long.valueOf(userRoleCacheMiss), Long.valueOf(ldapCache.getUserRolesCacheMissCount()));
	    assertEquals(Long.valueOf(userPubkeyCacheHit), Long.valueOf(ldapCache.getUserPubkeysCacheHitCount()));
	    assertEquals(Long.valueOf(userPubkeyCacheMiss), Long.valueOf(ldapCache.getUserPubkeysCacheMissCount()));
	    assertEquals(Long.valueOf(clearCache), Long.valueOf(ldapCache.getClearCacheCount()));
    }
}
