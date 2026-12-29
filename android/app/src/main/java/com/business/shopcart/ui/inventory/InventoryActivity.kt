package com.business.shopcart.ui.inventory

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.TextWatcher
import android.text.Editable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.activity.result.contract.ActivityResultContracts
import com.business.shopcart.App
import com.business.shopcart.R
import com.business.shopcart.data.entity.Category
import com.business.shopcart.data.entity.Product
import com.business.shopcart.databinding.ActivityInventoryBinding
import com.business.shopcart.databinding.DialogCategoryFormBinding
import com.business.shopcart.databinding.DialogProductFormBinding
import com.business.shopcart.databinding.ItemCategoryBinding
import com.business.shopcart.databinding.ItemManageProductBinding
import com.business.shopcart.databinding.TabCategoriesBinding
import com.business.shopcart.databinding.TabProductsBinding
import com.business.shopcart.databinding.TabStatsBinding
import com.business.shopcart.util.ImageLoader
import com.business.shopcart.util.ImageStorage
import com.business.shopcart.util.Ui
import com.business.shopcart.util.showStyled
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayoutMediator
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/** 库存管理：统计/商品/分类三个 Tab，商品与分类的增删改、库存调整、图片拍摄或相册选择 */
class InventoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInventoryBinding
    private val app: App get() = App.get()

    private val refreshListeners = mutableListOf<() -> Unit>()

    // ===== 图片选择（Activity 级，供 Fragment 复用） =====
    private var pendingImageCallback: ((File?) -> Unit)? = null
    private var cameraUri: Uri? = null
    private var pendingCameraFile: File? = null

    private val pickGallery =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val cb = pendingImageCallback
            pendingImageCallback = null
            if (uri == null || cb == null) return@registerForActivityResult
            lifecycleScope.launch {
                val file = withContext(Dispatchers.IO) { copyUriToCache(uri) }
                cb(file)
            }
        }

    private val takePicture =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val cb = pendingImageCallback
            val file = pendingCameraFile
            pendingImageCallback = null
            pendingCameraFile = null
            cameraUri = null
            cb?.invoke(if (success && file != null && file.exists()) file else null)
        }

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val uri = cameraUri
            if (granted && uri != null) {
                takePicture.launch(uri)
            } else {
                pendingImageCallback?.invoke(null)
                pendingImageCallback = null
                pendingCameraFile = null
                cameraUri = null
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInventoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_add -> { showAddChoice(); true }
                R.id.action_refresh -> { notifyDataChanged(); true }
                else -> false
            }
        }

        binding.viewPager.adapter = PagerAdapter(this)
        TabLayoutMediator(binding.tabLayout, binding.viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> "统计"
                1 -> "商品"
                else -> "分类"
            }
        }.attach()
    }

    fun onDataChanged(listener: () -> Unit) {
        refreshListeners.add(listener)
    }

    fun notifyDataChanged() {
        refreshListeners.forEach { it() }
    }

    // ===== 通用入口 =====

    private fun showAddChoice() {
        val options = arrayOf("添加商品", "添加分类")
        MaterialAlertDialogBuilder(this)
            .setTitle("添加")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showProductForm(null)
                    1 -> showCategoryForm(null)
                }
            }
            .showStyled()
    }

    // ===== 图片选择 =====

    fun pickImage(fromCamera: Boolean, callback: (File?) -> Unit) {
        pendingImageCallback = callback
        if (fromCamera) {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "img_${System.currentTimeMillis()}.jpg")
            pendingCameraFile = file
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            cameraUri = uri
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                takePicture.launch(uri)
            } else {
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        } else {
            pickGallery.launch("image/*")
        }
    }

    private fun copyUriToCache(uri: Uri): File? {
        return try {
            val dir = File(cacheDir, "gallery").apply { mkdirs() }
            val ext = contentResolver.getType(uri)?.substringAfterLast('/') ?: "jpg"
            val file = File(dir, "img_${System.currentTimeMillis()}.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            } ?: return null
            file
        } catch (e: Exception) {
            null
        }
    }

    // ===== 商品表单（添加 / 编辑共用） =====

    fun showProductForm(product: Product?) {
        val form = DialogProductFormBinding.inflate(layoutInflater)
        var selectedCategory = product?.category ?: ""
        var pickedImage: File? = null

        ImageLoader.load(form.ivPreview, product?.let { ImageStorage.firstImageOrEmpty(it.imagesJson) })

        product?.let {
            form.etName.setText(it.name)
            form.etDescription.setText(it.description)
            form.etUnit.setText(it.unit)
            form.etStock.setText(it.stock.toString())
            form.etPrice.setText(trimZero(it.price))
            form.etSuggest.setText(trimZero(it.suggest))
            form.etSpecifications.setText(specMapToLines(it.specificationsJson))
            if (it.category.isNotBlank()) form.btnChooseCategory.text = it.category
        }

        form.btnChooseCategory.setOnClickListener {
            lifecycleScope.launch {
                val cats = withContext(Dispatchers.IO) { app.inventoryManager.categories() }
                if (cats.isEmpty()) {
                    Ui.error(form.root, "请先添加分类")
                    return@launch
                }
                val names = cats.map { it.name }.toTypedArray()
                MaterialAlertDialogBuilder(this@InventoryActivity)
                    .setTitle("选择分类")
                    .setItems(names) { _, which ->
                        selectedCategory = names[which]
                        form.btnChooseCategory.text = selectedCategory
                    }
                    .showStyled()
            }
        }

        form.btnPickGallery.setOnClickListener {
            pickImage(false) { file ->
                if (file != null) {
                    pickedImage = file
                    form.ivPreview.setImageURI(Uri.fromFile(file))
                }
            }
        }
        form.btnPickCamera.setOnClickListener {
            pickImage(true) { file ->
                if (file != null) {
                    pickedImage = file
                    form.ivPreview.setImageURI(Uri.fromFile(file))
                }
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (product == null) "添加商品" else "编辑商品")
            .setView(form.root)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    saveProduct(product, selectedCategory, pickedImage, form, dialog)
                }
            }
    }

    private fun saveProduct(
        product: Product?,
        category: String,
        pickedImage: File?,
        form: DialogProductFormBinding,
        dialog: AlertDialog
    ) {
        val name = form.etName.text?.toString()?.trim().orEmpty()
        val description = form.etDescription.text?.toString()?.trim().orEmpty()
        val unit = form.etUnit.text?.toString()?.trim().orEmpty().ifBlank { "件" }
        val stock = form.etStock.text?.toString()?.toIntOrNull() ?: 10
        val priceStr = form.etPrice.text?.toString()?.trim().orEmpty()
        val suggestStr = form.etSuggest.text?.toString()?.trim().orEmpty()

        val errors = mutableListOf<String>()
        if (name.isBlank()) errors.add("商品名称")
        if (category.isBlank()) errors.add("分类")
        if (priceStr.isBlank()) errors.add("成本价")
        if (suggestStr.isBlank()) errors.add("零售价")
        if (errors.isNotEmpty()) {
            Ui.error(form.root, "请填写： ${errors.joinToString(", ")}")
            return
        }

        var price = priceStr.toDoubleOrNull() ?: 0.0
        val suggest = suggestStr.toDoubleOrNull() ?: 0.0

        if (price <= 0) {
            Ui.error(form.root, "成本价必须大于0")
            return
        }
        if (suggest < price) {
            Ui.error(form.root, "零售价不能低于成本价")
            return
        }
        // suggest == price → 自动按成本价 90% 折算（对齐 Python）
        if (suggest == price) {
            price = (suggest * 0.9 * 100).roundToInt() / 100.0
        }

        val specificationsJson = linesToSpecJson(form.etSpecifications.text?.toString().orEmpty())

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (product == null) {
                    app.inventoryManager.addProduct(
                        name = name,
                        description = description,
                        price = price,
                        suggest = suggest,
                        category = category,
                        stock = stock,
                        unit = unit,
                        imageFile = pickedImage,
                        specificationsJson = specificationsJson,
                        isFeatured = false
                    )
                } else {
                    // 编辑：先处理图片替换
                    var imagesJson = product.imagesJson
                    if (pickedImage != null) {
                        val cat = app.inventoryManager.categories().find { it.name == category }
                        val dirName = com.business.shopcart.data.InventoryManager.englishDirName(
                            category,
                            cat?.id ?: ""
                        )
                        val ext = pickedImage.extension.ifBlank { "jpg" }
                        val path = ImageStorage.saveProductImage(
                            this@InventoryActivity,
                            pickedImage,
                            dirName,
                            "${product.id}.$ext"
                        )
                        imagesJson = ImageStorage.toJson(listOf(path))
                    }
                    app.inventoryManager.updateProduct(
                        product.copy(
                            name = name,
                            description = description,
                            price = price,
                            suggest = suggest,
                            category = category,
                            stock = stock,
                            unit = unit,
                            imagesJson = imagesJson,
                            specificationsJson = specificationsJson
                        )
                    )
                }
            }
            if (result.first) {
                dialog.dismiss()
                Ui.ok(binding.root, result.second)
                notifyDataChanged()
            } else {
                Ui.error(form.root, result.second)
            }
        }
    }

    // ===== 分类表单（添加 / 编辑共用） =====

    fun showCategoryForm(category: Category?) {
        val form = DialogCategoryFormBinding.inflate(layoutInflater)
        category?.let {
            form.etCategoryName.setText(it.name)
            form.etCategoryDescription.setText(it.description)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (category == null) "添加分类" else "编辑分类")
            .setView(form.root)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .showStyled()
            .also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val name = form.etCategoryName.text?.toString()?.trim().orEmpty()
                    val description = form.etCategoryDescription.text?.toString()?.trim().orEmpty()
                    if (name.isBlank()) {
                        Ui.error(form.root, "请填写分类名称")
                        return@setOnClickListener
                    }
                    lifecycleScope.launch {
                        val result = withContext(Dispatchers.IO) {
                            if (category == null) {
                                app.inventoryManager.addCategory(name, description = description)
                            } else {
                                app.inventoryManager.editCategory(category.name, name, description)
                            }
                        }
                        if (result.first) {
                            dialog.dismiss()
                            Ui.ok(binding.root, result.second)
                            notifyDataChanged()
                        } else {
                            Ui.error(form.root, result.second)
                        }
                    }
                }
            }
    }

    // ===== 库存调整 =====

    fun showAdjustStock(product: Product) {
        val view = layoutInflater.inflate(R.layout.dialog_adjust_stock, null)
        val btnMinus = view.findViewById<android.widget.ImageView>(R.id.btnAdjustMinus)
        val btnPlus = view.findViewById<android.widget.ImageView>(R.id.btnAdjustPlus)
        val etQty = view.findViewById<EditText>(R.id.etAdjustQty)
        etQty.setText(product.stock.toString())
        btnMinus.setOnClickListener {
            val q = etQty.text?.toString()?.toIntOrNull() ?: product.stock
            etQty.setText(((q - 1).coerceAtLeast(0)).toString())
        }
        btnPlus.setOnClickListener {
            val q = etQty.text?.toString()?.toIntOrNull() ?: product.stock
            etQty.setText((q + 1).toString())
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("调整库存 - ${product.name}")
            .setView(view)
            .setPositiveButton("设置库存") { _, _ ->
                val qty = etQty.text?.toString()?.toIntOrNull() ?: return@setPositiveButton
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        app.inventoryManager.updateStock(product.id, qty)
                    }
                    Ui.ok(binding.root, "库存已更新")
                    notifyDataChanged()
                }
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    // ===== 删除确认 =====

    fun confirmDeleteProduct(product: Product) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除商品")
            .setMessage("确定要删除商品「${product.name}」吗？")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { app.inventoryManager.deleteProduct(product.id) }
                    Ui.ok(binding.root, "商品已删除")
                    notifyDataChanged()
                }
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    fun confirmDeleteCategory(category: Category) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除分类")
            .setMessage("确定要删除分类「${category.name}」吗？")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    val (ok, msg) = withContext(Dispatchers.IO) {
                        app.inventoryManager.deleteCategory(category.name)
                    }
                    if (ok) {
                        Ui.ok(binding.root, msg)
                        notifyDataChanged()
                    } else {
                        Ui.error(binding.root, msg)
                    }
                }
            }
            .setNegativeButton("取消", null)
            .showStyled()
    }

    // ===== 工具 =====

    private fun trimZero(value: Double): String {
        return if (value == value.toLong().toDouble()) value.toLong().toString()
        else value.toString()
    }

    private fun specMapToLines(specificationsJson: String): String {
        if (specificationsJson.isBlank() || specificationsJson == "{}") return ""
        val type = object : TypeToken<Map<String, String>>() {}.type
        val map: Map<String, String> = try {
            Gson().fromJson(specificationsJson, type) ?: emptyMap()
        } catch (e: Exception) {
            emptyMap()
        }
        return map.entries.joinToString("\n") { "${it.key}: ${it.value}" }
    }

    private fun linesToSpecJson(lines: String): String {
        val map = linkedMapOf<String, String>()
        lines.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isBlank()) return@forEach
            val idx = trimmed.indexOf(':')
            if (idx > 0) {
                map[trimmed.substring(0, idx).trim()] = trimmed.substring(idx + 1).trim()
            }
        }
        return Gson().toJson(map)
    }

    // ===== ViewPager Adapter =====

    private class PagerAdapter(activity: AppCompatActivity) :
        androidx.viewpager2.adapter.FragmentStateAdapter(activity) {
        override fun getItemCount(): Int = 3
        override fun createFragment(position: Int): Fragment = when (position) {
            0 -> StatsFragment()
            1 -> ProductsFragment()
            else -> CategoriesFragment()
        }
    }

    // ===== Tab 1: 统计 =====

    class StatsFragment : Fragment() {
        private var _binding: TabStatsBinding? = null
        private val binding get() = _binding!!
        private val app: App get() = App.get()

        override fun onCreateView(
            inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
        ): View {
            _binding = TabStatsBinding.inflate(inflater, container, false)
            return binding.root
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            binding.btnQuickAddProduct.setOnClickListener {
                (activity as? InventoryActivity)?.showProductForm(null)
            }
            binding.btnQuickAddCategory.setOnClickListener {
                (activity as? InventoryActivity)?.showCategoryForm(null)
            }
            (activity as? InventoryActivity)?.onDataChanged { refresh() }
            refresh()
        }

        private fun refresh() {
            viewLifecycleOwner.lifecycleScope.launch {
                val products = withContext(Dispatchers.IO) { app.inventoryManager.products() }
                if (_binding == null) return@launch
                binding.tvTotalProducts.text = products.size.toString()
                binding.tvTotalStock.text = products.sumOf { it.stock }.toString()
                val totalValue = products.sumOf { it.price * it.stock }
                binding.tvTotalValue.text = "¥${"%.2f".format(totalValue)}"
            }
        }

        override fun onDestroyView() {
            super.onDestroyView()
            _binding = null
        }
    }

    // ===== Tab 2: 商品 =====

    class ProductsFragment : Fragment() {
        private var _binding: TabProductsBinding? = null
        private val binding get() = _binding!!
        private val app: App get() = App.get()
        private var allProducts = listOf<Product>()
        private var searchQuery = ""
        private var selectedCategory = ""
        private lateinit var adapter: ProductAdapter

        override fun onCreateView(
            inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
        ): View {
            _binding = TabProductsBinding.inflate(inflater, container, false)
            return binding.root
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            adapter = ProductAdapter()
            val spanCount = (resources.configuration.screenWidthDp / 180).coerceAtLeast(2)
            binding.rvProducts.layoutManager = GridLayoutManager(context, spanCount)
            binding.rvProducts.adapter = adapter

            binding.etSearch.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim().orEmpty()
                    applyFilter()
                }
                override fun afterTextChanged(s: Editable?) {}
            })

            binding.btnCategory.setOnClickListener { showCategoryPicker() }
            (activity as? InventoryActivity)?.onDataChanged { refresh() }
            refresh()
        }

        private fun refresh() {
            viewLifecycleOwner.lifecycleScope.launch {
                allProducts = withContext(Dispatchers.IO) { app.inventoryManager.products() }
                if (_binding == null) return@launch
                applyFilter()
            }
        }

        private fun applyFilter() {
            if (_binding == null) return
            val filtered = allProducts.filter { p ->
                (selectedCategory.isBlank() || p.category == selectedCategory) &&
                    (searchQuery.isBlank() || p.name.contains(searchQuery, ignoreCase = true))
            }
            adapter.submit(filtered)
        }

        private fun showCategoryPicker() {
            viewLifecycleOwner.lifecycleScope.launch {
                val names = listOf("全部分类") + app.inventoryManager.categoriesForFilter()
                if (_binding == null) return@launch
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("选择分类")
                    .setItems(names.toTypedArray()) { _, which ->
                        selectedCategory = if (which == 0) "" else names[which]
                        if (_binding == null) return@setItems
                        binding.btnCategory.text = selectedCategory.ifBlank { "选择分类" }
                        applyFilter()
                    }
                    .showStyled()
            }
        }

        override fun onDestroyView() {
            super.onDestroyView()
            _binding = null
        }

        inner class ProductAdapter : RecyclerView.Adapter<ProductAdapter.VH>() {
            private var items = listOf<Product>()

            /** 不同分类对应不同浅色卡片背景 */
            private val categoryPalette = listOf(
                "#E3F2FD", "#E8F5E9", "#FFF3E0", "#F3E5F5",
                "#E0F7FA", "#FFFDE7", "#FCE4EC", "#F1F8E9"
            )

            fun submit(list: List<Product>) {
                items = list
                notifyDataSetChanged()
            }

            inner class VH(val b: ItemManageProductBinding) : RecyclerView.ViewHolder(b.root)

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
                val b = ItemManageProductBinding.inflate(
                    LayoutInflater.from(parent.context), parent, false
                )
                return VH(b)
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: VH, position: Int) {
                val p = items[position]
                holder.b.tvName.text = p.name
                holder.b.tvCategory.text = "分类：${p.category}"
                holder.b.tvStockPrice.text = "库存 ${p.stock} · ¥${"%.2f".format(p.price)}"
                val bg = categoryPalette[kotlin.math.abs(p.category.hashCode()) % categoryPalette.size]
                holder.b.root.setCardBackgroundColor(android.graphics.Color.parseColor(bg))
                holder.b.btnAdjust.setOnClickListener {
                    (activity as? InventoryActivity)?.showAdjustStock(p)
                }
                holder.b.btnEdit.setOnClickListener {
                    (activity as? InventoryActivity)?.showProductForm(p)
                }
                holder.b.btnDelete.setOnClickListener {
                    (activity as? InventoryActivity)?.confirmDeleteProduct(p)
                }
            }
        }
    }

    // ===== Tab 3: 分类 =====

    class CategoriesFragment : Fragment() {
        private var _binding: TabCategoriesBinding? = null
        private val binding get() = _binding!!
        private val app: App get() = App.get()
        private lateinit var adapter: CategoryAdapter

        override fun onCreateView(
            inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
        ): View {
            _binding = TabCategoriesBinding.inflate(inflater, container, false)
            return binding.root
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            adapter = CategoryAdapter()
            binding.rvCategories.layoutManager = LinearLayoutManager(context)
            binding.rvCategories.adapter = adapter
            (activity as? InventoryActivity)?.onDataChanged { refresh() }
            refresh()
        }

        private fun refresh() {
            viewLifecycleOwner.lifecycleScope.launch {
                val cats = withContext(Dispatchers.IO) { app.inventoryManager.categories() }
                val counts = withContext(Dispatchers.IO) {
                    cats.associate { it.name to app.inventoryManager.productsByCategory(it.name).size }
                }
                if (_binding == null) return@launch
                adapter.submit(cats, counts)
            }
        }

        override fun onDestroyView() {
            super.onDestroyView()
            _binding = null
        }

        inner class CategoryAdapter : RecyclerView.Adapter<CategoryAdapter.VH>() {
            private var items = listOf<Category>()
            private var counts = mapOf<String, Int>()

            fun submit(list: List<Category>, countMap: Map<String, Int>) {
                items = list
                counts = countMap
                notifyDataSetChanged()
            }

            inner class VH(val b: ItemCategoryBinding) : RecyclerView.ViewHolder(b.root)

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
                val b = ItemCategoryBinding.inflate(
                    LayoutInflater.from(parent.context), parent, false
                )
                return VH(b)
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: VH, position: Int) {
                val c = items[position]
                holder.b.tvName.text = c.name
                val count = counts[c.name] ?: 0
                holder.b.tvCount.text = "$count 个商品"
                holder.b.btnEdit.setOnClickListener {
                    (activity as? InventoryActivity)?.showCategoryForm(c)
                }
                holder.b.btnDelete.setOnClickListener {
                    (activity as? InventoryActivity)?.confirmDeleteCategory(c)
                }
            }
        }
    }
}
