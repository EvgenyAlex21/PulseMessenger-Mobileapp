package com.pulse.messenger.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseConfigPolicyTest {
    @Test fun acceptsHttpsProjectOriginsOnly() {
        assertTrue(SupabaseConfigPolicy.isValidProjectUrl("https://example.supabase.co"))
        assertTrue(SupabaseConfigPolicy.isValidProjectUrl("https://example.supabase.co/"))
        assertFalse(SupabaseConfigPolicy.isValidProjectUrl("http://example.supabase.co"))
        assertFalse(SupabaseConfigPolicy.isValidProjectUrl("https://user:pass@example.supabase.co"))
        assertFalse(SupabaseConfigPolicy.isValidProjectUrl("https://example.supabase.co/path"))
        assertFalse(SupabaseConfigPolicy.isValidProjectUrl("https://example.supabase.co:444"))
        assertFalse(SupabaseConfigPolicy.isValidProjectUrl("https://example.supabase.co?token=x"))
    }

    @Test fun rejectsSecretAndServiceRoleKeys() {
        assertTrue(SupabaseConfigPolicy.isValidPublishableKey("sb_publishable_12345678"))
        assertFalse(SupabaseConfigPolicy.isValidPublishableKey("sb_secret_12345678"))
        assertFalse(SupabaseConfigPolicy.isValidPublishableKey("eyJhbGciOiJIUzI1NiJ9.eyJyb2xlIjoic2VydmljZV9yb2xlIn0.signature", "service_role"))
        assertTrue(SupabaseConfigPolicy.isValidPublishableKey("a".repeat(100) + ".payload.signature", "anon"))
    }
}
