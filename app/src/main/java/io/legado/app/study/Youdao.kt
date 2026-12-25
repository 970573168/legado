package io.legado.app.study

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.widget.Toast

/** No implicit fallback to the user's system-wide default text processor. */
internal class Youdao(private val host: Activity) {
    private val pkg = "com.youdao.dict"
    private val prefs = host.getSharedPreferences("study", Context.MODE_PRIVATE)
    private fun request(term: String) = Intent(Intent.ACTION_PROCESS_TEXT).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_PROCESS_TEXT, term)
        putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        setPackage(pkg)
    }
    fun lookup(term: String) {
        val saved = prefs.getString("youdaoEntry", null)?.let { ComponentName.unflattenFromString(it) }
        if (saved != null && saved.packageName == pkg && launch(request(term).setComponent(saved))) return
        if (saved != null) prefs.edit().remove("youdaoEntry").apply()
        val targets = host.packageManager.queryIntentActivities(request(term), PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported && it.activityInfo.packageName == pkg }
            .distinctBy { it.activityInfo.name }
        if (targets.size > 1) {
            val labels = targets.map { it.loadLabel(host.packageManager).toString() }.toTypedArray()
            AlertDialog.Builder(host).setTitle("选择有道查词入口").setItems(labels) { _, i ->
                val component = ComponentName(pkg, targets[i].activityInfo.name)
                if (launch(request(term).setComponent(component)))
                    prefs.edit().putString("youdaoEntry", component.flattenToString()).apply()
                else fallback(term)
            }.setNegativeButton("取消", null).show()
        } else if (!launch(request(term))) fallback(term)
    }
    private fun launch(intent: Intent) = runCatching { host.startActivity(intent) }.isSuccess
    private fun fallback(term: String) {
        AlertDialog.Builder(host).setTitle(term)
            .setMessage("找不到有道划词入口。请确认已安装网易有道词典，或尝试分享到有道。")
            .setPositiveButton("分享到有道") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .setPackage(pkg).putExtra(Intent.EXTRA_TEXT, term)
                if (!launch(share)) Toast.makeText(host, "当前有道版本不支持分享查词", Toast.LENGTH_LONG).show()
            }.setNeutralButton("复制") { _, _ ->
                host.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("英语", term))
            }.setNegativeButton("取消", null).show()
    }
}
