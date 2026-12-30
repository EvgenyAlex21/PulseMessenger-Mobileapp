package org.junit
import kotlin.reflect.KClass
@Target(AnnotationTarget.FUNCTION) annotation class After
@Target(AnnotationTarget.FUNCTION) annotation class Test
object Assert {
    fun assertArrayEquals(expected: ByteArray, actual: ByteArray?) {}
    fun assertEquals(expected: Any?, actual: Any?) {}
    fun assertFalse(value: Boolean) {}
    fun assertNull(value: Any?) {}
    fun assertTrue(value: Boolean) {}
    fun <T : Throwable> assertThrows(clazz: Class<T>, block: () -> Unit): T = TODO()
}
