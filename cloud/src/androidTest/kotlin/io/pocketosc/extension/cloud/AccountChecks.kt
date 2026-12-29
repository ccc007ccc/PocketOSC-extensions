package io.pocketosc.extension.cloud

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.runBlocking

/** Each phase runs in a fresh process. Uses only the library test application's own storage. */
class AccountChecks : Instrumentation() {
    private lateinit var phase: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        phase = checkNotNull(arguments?.getString("phase"))
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val code = try {
            check(targetContext.packageName == "io.pocketosc.extension.cloud.test")
            val accounts = Accounts(targetContext)
            runBlocking {
                when (phase) {
                    "save" -> {
                        check(accounts.current() == null)
                        accounts.save(Account("sample-account", "dummy-secret"))
                        val raw = targetContext.noBackupFilesDir.resolve("account.v1").readBytes().decodeToString()
                        check(!raw.contains("sample-account") && !raw.contains("dummy-secret"))
                    }
                    "replace" -> {
                        val first = checkNotNull(accounts.current())
                        check(first.key == "sample-account" && first.secret == "dummy-secret")
                        accounts.save(Account("second", pro = true))
                        check(accounts.current()?.id != first.id)
                    }
                    "clear" -> {
                        val second = checkNotNull(accounts.current())
                        check(second.key == "second" && second.pro && second.secret.isEmpty())
                        accounts.clear()
                    }
                    "empty" -> check(accounts.current() == null)
                    else -> error("Unknown phase")
                }
            }
            report.putString("result", "PASS")
            Activity.RESULT_OK
        } catch (failure: Exception) {
            report.putString("failure", failure.javaClass.name + " " + failure.stackTrace.firstOrNull())
            Activity.RESULT_CANCELED
        }
        finish(code, report)
    }
}
