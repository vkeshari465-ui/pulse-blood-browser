package com.pulseai.browser;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class UrlUtilTest {
    private static final String S = "https://s.test/?q=";

    @Test public void keepsFullAddress() {
        assertEquals("http://a.com/x", UrlUtil.resolve(" http://a.com/x ", S));
    }

    @Test public void addsHttps() {
        assertEquals("https://github.com/a", UrlUtil.resolve("github.com/a", S));
        assertEquals("https://192.168.1.1", UrlUtil.resolve("192.168.1.1", S));
    }

    @Test public void searchesEverythingElse() {
        assertEquals(S + "hello+world", UrlUtil.resolve("hello world", S));
        assertEquals(S + "3.14", UrlUtil.resolve("3.14", S));
        assertEquals(S + "javascript%3Aalert%281%29", UrlUtil.resolve("javascript:alert(1)", S));
    }
}
