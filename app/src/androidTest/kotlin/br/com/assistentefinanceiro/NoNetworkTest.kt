package br.com.assistentefinanceiro

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoNetworkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun appDeclaresNoNetworkPermission() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val declared = info.requestedPermissions.orEmpty()

        assertFalse("android.permission.INTERNET" in declared)
        assertFalse("android.permission.ACCESS_NETWORK_STATE" in declared)
    }

    @Test
    fun appIsExcludedFromBackup() {
        val allowsBackup = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP

        assertTrue(allowsBackup == 0)
    }
}
