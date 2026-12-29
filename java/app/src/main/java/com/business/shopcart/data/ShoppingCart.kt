package com.business.shopcart.data

import com.business.shopcart.data.entity.Product

/** 购物车条目：商品快照，unitPrice 优先取折扣价；折扣价仅当低于零售价时生效 */
class CartItem(
    val productId: String,
    val productName: String,
    val price: Double,
    val suggest: Double,
    var quantity: Int,
    val image: String = "",
    val specificationsJson: String = "{}",
    var discountPrice: Double? = null
) {
    val unitPrice: Double
        get() = discountPrice ?: suggest

    val subtotal: Double
        get() = unitPrice * quantity
}

/** 内存购物车：同品合并数量，金额口径对齐 Python ShoppingCart（subtotal 零售价合计，total 扣折扣后） */
class ShoppingCart {
    val items = LinkedHashMap<String, CartItem>()
    var coupon: Double? = null

    fun addItem(product: Product, quantity: Int = 1) {
        val existing = items[product.id]
        if (existing != null) {
            existing.quantity += quantity
        } else {
            val image = product.imagesJson.let {
                // 首图路径原样保留，解析交给显示层
                com.business.shopcart.util.ImageStorage.firstImageOrEmpty(it)
            }
            items[product.id] = CartItem(
                productId = product.id,
                productName = product.name,
                price = product.price,
                suggest = product.suggest,
                quantity = quantity,
                image = image,
                specificationsJson = product.specificationsJson
            )
        }
    }

    fun removeItem(productId: String) {
        items.remove(productId)
    }

    fun updateQuantity(productId: String, quantity: Int) {
        if (quantity <= 0) {
            items.remove(productId)
        } else {
            items[productId]?.quantity = quantity
        }
    }

    fun updateDiscountPrice(productId: String, discountPrice: Double?) {
        items[productId]?.discountPrice = discountPrice
    }

    fun clear() {
        items.clear()
        coupon = null
    }

    val itemCount: Int
        get() = items.values.sumOf { it.quantity }

    /** 商品合计（零售价口径，不含折扣），对齐 Python ShoppingCart.subtotal */
    val subtotal: Double
        get() = items.values.sumOf { it.suggest * it.quantity }

    /** 商品折扣合计 */
    val itemDiscount: Double
        get() = items.values.sumOf {
            val d = it.discountPrice
            if (d != null && d < it.suggest) (it.suggest - d) * it.quantity else 0.0
        }

    /** 优惠券金额（当前无优惠券功能，恒 0） */
    val discount: Double
        get() = coupon ?: 0.0

    /** 应付总额 = 商品合计 - 商品折扣 - 优惠券，对齐 Python ShoppingCart.total */
    val total: Double
        get() = subtotal - itemDiscount - discount
}
