package com.business.shopcart.ui.common

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.business.shopcart.App
import com.business.shopcart.data.entity.Address
import com.business.shopcart.databinding.DialogAddressFormBinding
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 新增/编辑收货地址表单，个人中心与购物车收件人选择共用 */
object AddressFormDialog {

    fun show(
        activity: AppCompatActivity,
        userId: Long,
        address: Address? = null,
        onSaved: (Address?) -> Unit = {}
    ) {
        val app = App.get()
        val form = DialogAddressFormBinding.inflate(activity.layoutInflater)
        address?.let {
            form.etAddrName.setText(it.name)
            form.etAddrPhone.setText(it.phone)
            form.etAddrDetail.setText(it.address)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(if (address == null) "新增地址" else "编辑地址")
            .setView(form.root)
            .setPositiveButton(if (address == null) "新增" else "保存", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val name = form.etAddrName.text?.toString()?.trim().orEmpty()
                    val phone = form.etAddrPhone.text?.toString()?.trim().orEmpty()
                    val detail = form.etAddrDetail.text?.toString()?.trim().orEmpty()
                    activity.lifecycleScope.launch {
                        val (ok, msg) = withContext(Dispatchers.IO) {
                            if (address == null) {
                                app.userManager.addAddress(userId, name, phone, detail)
                            } else {
                                app.userManager.updateAddress(address.id, name, phone, detail)
                            }
                        }
                        if (ok) {
                            dialog.dismiss()
                            Ui.ok(form.root, msg)
                            // 新增场景回传刚保存的地址（position 最大即最新），编辑场景回传原对象
                            val saved = if (address == null) {
                                withContext(Dispatchers.IO) {
                                    app.userManager.listAddresses(userId).maxByOrNull { it.position }
                                }
                            } else address
                            onSaved(saved)
                        } else {
                            Ui.error(form.root, msg)
                        }
                    }
                }
            }
    }
}
