package org.junit
fun assertArrayEquals(expected: ByteArray, actual: ByteArray?) = Assert.assertArrayEquals(expected, actual)
fun assertEquals(expected: Any?, actual: Any?) = Assert.assertEquals(expected, actual)
fun assertFalse(value: Boolean) = Assert.assertFalse(value)
fun assertNull(value: Any?) = Assert.assertNull(value)
fun assertTrue(value: Boolean) = Assert.assertTrue(value)
fun <T : Throwable> assertThrows(clazz: Class<T>, block: () -> Unit): T = Assert.assertThrows(clazz, block)
