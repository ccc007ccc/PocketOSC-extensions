package io.pocketosc.extension.cloud

import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import io.pocketosc.extension.runtime.SetupActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

abstract class AccountSettings : SetupActivity() {
    protected abstract val introduction: Int
    protected abstract val keyHint: Int
    protected open val secretHint: Int? = null
    protected open val proOption: Int? = null
    protected open fun accountChanged() = Unit

    override fun onCreate(saved: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(saved)
        val accounts = Accounts(this)
        label(getText(introduction))
        val status = label("")
        val key = credential(keyHint)
        val secret = secretHint?.let { credential(it) }
        val pro = proOption?.let { title ->
            CheckBox(this).also {
                it.setText(title)
                it.minHeight = dp(52)
                it.isSaveEnabled = false
                panel.addView(it)
            }
        }

        val controls = mutableListOf<View>()
        fun update(change: suspend () -> Unit) {
            controls.forEach { it.isEnabled = false }
            status.setText(R.string.busy)
            scope.launch {
                try {
                    change()
                    val current = accounts.current()
                    status.setText(if (current == null) R.string.empty else R.string.configured)
                    pro?.isChecked = current?.pro == true
                    key.text.clear()
                    secret?.text?.clear()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    status.setText(R.string.cannot_store)
                } finally {
                    controls.forEach { it.isEnabled = true }
                }
            }
        }

        val save = action(R.string.save) {
            val account = try {
                val second = secret?.text?.toString()?.trim().orEmpty()
                require(secret == null || second.isNotEmpty())
                Account(key.text.toString().trim(), second, pro?.isChecked == true)
            } catch (_: IllegalArgumentException) {
                status.setText(R.string.invalid)
                return@action
            }
            update {
                accounts.save(account)
                accountChanged()
            }
        }
        val clear = action(R.string.clear) {
            update {
                accounts.clear()
                accountChanged()
            }
        }
        controls += listOfNotNull(key, secret, pro, save, clear)
        update {}
        label(getText(R.string.storage), 14f)
        backgroundSettings()
    }

    private fun credential(title: Int) = EditText(this).apply {
        setHint(title)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        filters = arrayOf(InputFilter.LengthFilter(1025))
        minHeight = dp(56)
        panel.addView(this)
    }
}
