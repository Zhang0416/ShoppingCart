package com.business.shopcart.util

import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

object Ui {
    fun ok(view: View, message: String) {
        Snackbar.make(view, message, Snackbar.LENGTH_LONG)
            .setBackgroundTint(0xFF2E7D32.toInt())
            .setTextColor(0xFFFFFFFF.toInt())
            .show()
    }

    fun error(view: View, message: String) {
        Snackbar.make(view, message, Snackbar.LENGTH_LONG)
            .setBackgroundTint(0xFFCCCCCC.toInt())
            .setTextColor(0xFFE63333.toInt())
            .show()
    }

    fun info(context: Context, message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 订单状态着色：已完成绿、已发货蓝、待处理橙、已取消灰、未知深灰 */
    fun orderStatusColor(status: String): Int = when (status) {
        "delivered" -> 0xFF2E7D32.toInt()
        "shipped" -> 0xFF1565C0.toInt()
        "pending" -> 0xFFEF6C00.toInt()
        "cancelled" -> 0xFF757575.toInt()
        else -> 0xFF616161.toInt()
    }

    /** 对话框底部按钮统一处理：返回/后退浅橙底；关闭/取消置灰；两个按钮靠左右两端自然宽度；三个及以上等间距铺满 */
    fun styleDialogButtons(dialog: AlertDialog) {
        val buttons = listOf(
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE),
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL),
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        )
        for (btn in buttons.filterNotNull()) {
            val label = btn.text?.toString().orEmpty()
            when (label) {
                "返回", "后退" -> {
                    btn.setBackgroundColor(0xFFFFE0B2.toInt())
                    btn.setTextColor(0xFFB35900.toInt())
                }
                "关闭", "取消" -> {
                    btn.setBackgroundColor(0xFFE0E0E0.toInt())
                    btn.setTextColor(0xFF616161.toInt())
                }
            }
        }
        val bar = buttons.filterNotNull().firstOrNull()?.parent as? android.widget.LinearLayout ?: return
        val visible = (0 until bar.childCount)
            .map { bar.getChildAt(it) }
            .filter { it.visibility == View.VISIBLE && it is android.widget.Button }
        if (visible.size == 2) {
            // 按钮取自然宽度（四字按钮不被裁），中间空隙弹性伸展实现靠左右两端
            for (v in visible) {
                v.layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            bar.addView(
                android.widget.Space(bar.context),
                bar.indexOfChild(visible[1]),
                android.widget.LinearLayout.LayoutParams(0, 1, 1f)
            )
        } else if (visible.size >= 3) {
            for (v in visible) {
                v.layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
        }
    }
}

fun MaterialAlertDialogBuilder.showStyled(): AlertDialog =
    show().also { Ui.styleDialogButtons(it) }
