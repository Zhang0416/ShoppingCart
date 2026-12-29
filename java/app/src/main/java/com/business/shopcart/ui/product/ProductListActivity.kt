package com.business.shopcart.ui.product

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.business.shopcart.App
import com.business.shopcart.R
import com.business.shopcart.data.entity.Product
import com.business.shopcart.databinding.ActivityProductListBinding
import com.business.shopcart.databinding.DialogProductDetailBinding
import com.business.shopcart.ui.cart.CartActivity
import com.business.shopcart.util.ImageLoader
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.launch

/** 商品列表页：网格双列，支持分类筛选、关键词搜索，点卡片看详情、加购（右上角购物车徽章） */
class ProductListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProductListBinding
    private val app: App get() = App.get()
    private val gson = Gson()

    private var allProducts: List<Product> = emptyList()
    private var filtered: List<Product> = emptyList()
    private var categoryFilter = "全部"
    private lateinit var adapter: ProductAdapter
    private var badgeView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProductListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = ProductAdapter(
            onAdd = { addToCart(it) },
            onDetail = { showDetail(it) }
        )
        val spanCount = (resources.configuration.screenWidthDp / 180).coerceAtLeast(2)
        binding.rvProducts.layoutManager = GridLayoutManager(this, spanCount)
        binding.rvProducts.adapter = adapter

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })

        binding.btnCategory.setOnClickListener { showCategoryMenu() }
    }

    override fun onResume() {
        super.onResume()
        loadProducts()
        updateBadge()
    }

    private fun loadProducts() {
        lifecycleScope.launch {
            allProducts = app.inventoryManager.products()
            applyFilter()
        }
    }

    /** 筛选链：分类（全部/热门/具体类）→ 搜索词匹配名称与描述 */
    private fun applyFilter() {
        var list = allProducts
        if (categoryFilter == "热门") {
            list = list.filter { it.isFeatured }
        } else if (categoryFilter != "全部") {
            list = list.filter { it.category == categoryFilter }
        }
        val search = binding.etSearch.text.toString().trim().lowercase()
        if (search.isNotEmpty()) {
            list = list.filter {
                it.name.lowercase().contains(search) || it.description.lowercase().contains(search)
            }
        }
        filtered = list
        adapter.submit(filtered)
    }

    private fun showCategoryMenu() {
        lifecycleScope.launch {
            val items = listOf("全部分类", "热门") + app.inventoryManager.categoriesForFilter()
            MaterialAlertDialogBuilder(this@ProductListActivity)
                .setItems(items.toTypedArray()) { _, which ->
                    categoryFilter = if (which == 0) "全部" else items[which]
                    binding.btnCategory.text = items[which]
                    applyFilter()
                }
                .showStyled()
        }
    }

    private fun addToCart(product: Product) {
        if (product.stock <= 0) {
            Ui.error(binding.root, "商品库存不足")
            return
        }
        app.cart.addItem(product, 1)
        Ui.ok(binding.root, "已添加 ${product.name} 到购物车")
        updateBadge()
    }

    private fun updateBadge() {
        val count = app.cart.itemCount
        badgeView?.let { badge ->
            if (count > 0) {
                badge.visibility = View.VISIBLE
                badge.text = if (count > 99) "99+" else count.toString()
            } else {
                badge.visibility = View.GONE
            }
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu_product_cart, menu)
        val item = menu.findItem(R.id.action_cart)
        val view = item.actionView
        badgeView = view?.findViewById(R.id.tvBadge)
        view?.setOnClickListener {
            startActivity(Intent(this, CartActivity::class.java))
        }
        updateBadge()
        return true
    }

    private fun showDetail(product: Product) {
        val dialogBinding = DialogProductDetailBinding.inflate(layoutInflater)
        ImageLoader.load(dialogBinding.ivDetail, com.business.shopcart.util.ImageStorage.firstImageOrEmpty(product.imagesJson))
        dialogBinding.tvDetailName.text = product.name
        dialogBinding.tvDetailPrice.text = "价格: ￥${"%.1f".format(product.suggest)}"
        dialogBinding.tvChipCategory.text = product.category
        dialogBinding.tvChipStock.text = "库存: ${product.stock}"
        // 描述按中英文标点分行
        val descLines = product.description.split(Regex("[,:;，：；。]"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        dialogBinding.tvDetailDesc.text = descLines.joinToString("\n")
        dialogBinding.tvDetailSpec.text = formatSpecifications(product.specificationsJson)
        dialogBinding.tvDetailId.text = "商品ID: ${product.id}"

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()
        dialogBinding.btnDetailAdd.setOnClickListener {
            addToCart(product)
            dialog.dismiss()
        }
        dialog.show()
        Ui.styleDialogButtons(dialog)
    }

    private fun formatSpecifications(specJson: String): String {
        if (specJson.isBlank() || specJson == "{}") return ""
        return try {
            val obj: JsonObject = gson.fromJson(specJson, JsonObject::class.java) ?: return ""
            obj.entrySet().joinToString("\n") { (key, value) ->
                val rendered = when {
                    value.isJsonArray -> value.asJsonArray.joinToString(", ") { it.asString }
                    else -> value.asString
                }
                "$key: $rendered"
            }
        } catch (e: Exception) {
            ""
        }
    }

    private inner class ProductAdapter(
        val onAdd: (Product) -> Unit,
        val onDetail: (Product) -> Unit
    ) : RecyclerView.Adapter<ProductAdapter.VH>() {

        private var items: List<Product> = emptyList()

        fun submit(list: List<Product>) {
            items = list
            notifyDataSetChanged()
        }

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val iv: android.widget.ImageView = view.findViewById(R.id.ivProduct)
            val tvName: TextView = view.findViewById(R.id.tvName)
            val tvPrice: TextView = view.findViewById(R.id.tvPrice)
            val tvStock: TextView = view.findViewById(R.id.tvStock)
            val btnAdd: com.google.android.material.button.MaterialButton = view.findViewById(R.id.btnAdd)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_product, parent, false)
            return VH(view)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val p = items[position]
            ImageLoader.load(holder.iv, com.business.shopcart.util.ImageStorage.firstImageOrEmpty(p.imagesJson))
            holder.tvName.text = p.name
            holder.tvPrice.text = "¥${"%.1f".format(p.suggest)}"
            holder.tvStock.text = "库存: ${p.stock}"
            holder.btnAdd.setOnClickListener { onAdd(p) }
            holder.itemView.setOnClickListener { onDetail(p) }
        }
    }
}
