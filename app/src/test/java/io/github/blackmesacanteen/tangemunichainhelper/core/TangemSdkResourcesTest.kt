package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Tangem SDK's NFC sheet reads `com.google.android.material.R.attr.editTextStyle`
 * (`NoAutofillTextInputEditText.kt:26` @ 873e4db). Material Components 1.13.0 and later no longer
 * have that field, and every card scan then fails with `NoSuchFieldError`; nothing in the build
 * notices. This test fails when the Material version is raised too far.
 */
class TangemSdkResourcesTest {

    @Test
    fun `Material still has the attribute the Tangem SDK sheet reads`() {
        val field = Class.forName("com.google.android.material.R\$attr").getField("editTextStyle")

        assertEquals(Int::class.javaPrimitiveType, field.type)
    }
}
