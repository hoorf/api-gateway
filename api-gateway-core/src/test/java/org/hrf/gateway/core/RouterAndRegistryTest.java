package org.hrf.gateway.core;

import org.hrf.Router;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.registry.ApiRegistry;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class RouterAndRegistryTest {

    @Test
    public void registryRejectsDuplicateNames() {
        try {
            new ApiRegistry(Arrays.asList(new ApiDefinition("a"), new ApiDefinition("a")));
            fail("expected duplicate failure");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("Duplicate"));
        }
    }

    @Test
    public void registrySwapsSnapshotAtomicallyAndLookupWorks() {
        ApiRegistry registry = new ApiRegistry(Arrays.asList(new ApiDefinition("a")));
        assertNotNull(registry.get("a"));
        assertNull(registry.get("b"));
        registry.replaceAll(Arrays.asList(new ApiDefinition("b")));
        assertNull(registry.get("a"));
        assertNotNull(registry.get("b"));
        assertEquals(1, registry.size());
    }

    @Test
    public void routerRoutesKnownApiAndThrows404ForMissing() {
        ApiRegistry registry = new ApiRegistry(Arrays.asList(new ApiDefinition("org.hrf.user")));
        Router router = new Router(registry);
        GatewayContext ctx = new GatewayContext(new MockHttpServletRequest(), new MockHttpServletResponse(), "r1");
        ctx.setApiName("org.hrf.user");
        ApiDefinition def = router.route(ctx);
        assertEquals("org.hrf.user", def.getApiName());
        assertEquals(def, ctx.getApiDefinition());

        GatewayContext missing = new GatewayContext(new MockHttpServletRequest(), new MockHttpServletResponse(), "r2");
        missing.setApiName("missing.api");
        try {
            router.route(missing);
            fail("expected API_NOT_FOUND");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.API_NOT_FOUND, e.getErrorCode());
        }
    }
}
