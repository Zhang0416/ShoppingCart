from kivy.uix.screenmanager import ScreenManager
from kivymd.app import MDApp
from kivymd.uix.label import MDLabel
from kivymd.uix.snackbar import MDSnackbar
from kivymd.uix.dialog import MDDialog
from kivy.metrics import sp
from kivy.core.window import Window
from kivy.utils import platform

# Patch MDDialog: 默认 size_hint_y=None，避免 dialog 高度占满窗口
# 导致 BaseDialog 的 RoundedRectangle 在 DialogContainer 之外露出黑色背景
_original_md_dialog_init = MDDialog.__init__
def _patched_md_dialog_init(self, *args, **kwargs):
    if 'size_hint_y' not in kwargs and 'size_hint' not in kwargs:
        kwargs['size_hint_y'] = None
    _original_md_dialog_init(self, *args, **kwargs)
MDDialog.__init__ = _patched_md_dialog_init

from screens.assets.config_chinese import register_chinese_font, set_kivymd_global_font
from screens.components.models import ShoppingCart, OrderManager, InventoryManager, Database
from screens.components.bluetooth_printer import BluetoothPrinterManager
from screens.login_screen import LoginScreen, UserManager
from screens.home_screen import HomeScreen
from screens.product_screen import ProductScreen
from screens.cart_screen import CartScreen
from screens.checkout_screen import CheckoutScreen
from screens.profile_screen import ProfileScreen
from screens.orders_screen import OrdersScreen
from screens.inventory_screen import InventoryScreen

import os
from kivy.resources import resource_add_path


class ShoppingCartApp(MDApp):
    def __init__(self, **kwargs):
        super().__init__(**kwargs)
        self.db = Database()
        self.cart = ShoppingCart()
        self.order_manager = OrderManager()
        self.inventory_manager = InventoryManager(self.db)
        self.screen_manager = None
        # 用户管理器
        self.user_manager = UserManager()
        self.user_info = None
        self.current_user = None
        # 蓝牙打印机管理器
        self.bluetooth_printer_manager = BluetoothPrinterManager()
        # 应用版本号（从 buildozer.spec 读取）
        self.app_version = self._load_app_version()

    def _load_app_version(self):
        """读取应用版本号：PC端从 buildozer.spec 读取，Android端从 PackageManager 读取"""
        import re
        from kivy.utils import platform

        # PC 端：直接读取 buildozer.spec
        try:
            spec_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'buildozer.spec')
            with open(spec_path, 'r', encoding='utf-8') as f:
                for line in f:
                    m = re.match(r'^version\s*=\s*(\S+)', line.strip())
                    if m:
                        return m.group(1)
        except Exception:
            pass

        # Android 端：通过 PackageManager 读取 versionName（buildozer.spec 中的 version）
        if platform == 'android':
            try:
                from jnius import autoclass
                PythonActivity = autoclass('org.kivy.android.PythonActivity')
                activity = PythonActivity.mActivity
                pm = activity.getPackageManager()
                pn = activity.getPackageName()
                pi = pm.getPackageInfo(pn, 0)
                return str(pi.versionName)
            except Exception:
                pass

        return "1.0.0"

    def build(self):
        """构建应用"""
        self.theme_cls.theme_style = "Light"  # 浅色主题
        self.theme_cls.primary_palette = "Blue"
        self.theme_cls.accent_palette = "Orange"

        # 平台适配：移动端全屏自适应，PC端固定为手机尺寸
        if platform in ('android', 'ios'):
            Window.fullscreen = 'auto'
        else:
            # PC端模拟 6.7 英寸手机屏幕（约 450×900 像素）
            Window.size = (450, 900)
            Window.minimum_width = 400
            Window.minimum_height = 800
            Window.maximum_width = 500
            Window.maximum_height = 1000

        # Android软键盘适配：输入框自动滚动到键盘上方，避免被遮挡
        if platform == 'android':
            Window.softinput_mode = 'below_target'
            try:
                from jnius import autoclass
                PythonActivity = autoclass('org.kivy.android.PythonActivity')
                LayoutParams = autoclass('android.view.WindowManager$LayoutParams')
                activity = PythonActivity.mActivity
                activity.getWindow().setSoftInputMode(LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            except Exception:
                pass

        # 0. 注册图片资源根目录，确保运行时保存的图片能被找到
        if platform == 'android':
            resource_add_path(self.user_data_dir)
        else:
            resource_add_path(os.path.dirname(os.path.abspath(__file__)))

        # 1. 注册中文字体（全局仅需调用一次）
        register_chinese_font()

        # 2. 设置KivyMD全局字体（所有控件自动使用中文字体）
        set_kivymd_global_font(self.theme_cls)

        # 3. 创建屏幕管理器, 添加各个页面
        self.screen_manager = ScreenManager(size=(sp(450), sp(800)))
        self.screen_manager.add_widget(LoginScreen())
        self.screen_manager.add_widget(HomeScreen())
        self.screen_manager.add_widget(ProductScreen())
        self.screen_manager.add_widget(CartScreen())
        self.screen_manager.add_widget(CheckoutScreen())
        self.screen_manager.add_widget(ProfileScreen())
        self.screen_manager.add_widget(OrdersScreen())
        self.screen_manager.add_widget(InventoryScreen())

        return self.screen_manager

    def show_login(self):
        """显示登录界面"""
        self.screen_manager.current = "login"

    def show_home(self):
        """显示主页"""
        self.screen_manager.current = "home"

    def show_products(self):
        """显示商品界面"""
        self.screen_manager.current = "products"

    def show_cart(self):
        """显示购物车界面"""
        self.screen_manager.current = "cart"

    def show_checkout(self):
        """显示结算界面"""
        self.screen_manager.current = "checkout"

    def show_profile(self):
        """显示个人中心"""
        self.screen_manager.current = "profile"

    def show_orders(self):
        """显示订单管理"""
        self.screen_manager.current = "orders"

    def show_inventory(self):
        """显示库存管理"""
        self.screen_manager.current = "inventory"

    def resolve_image_path(self, image_path):
        """将图片相对路径解析为当前平台的绝对路径。
        仅对运行时添加的图片（存在于文件系统中）返回绝对路径；
        预打包的图片（APK assets 中）保留相对路径，让 resource_find 查找。"""
        if not image_path:
            return ""
        if image_path.startswith(('http://', 'https://')):
            return image_path
        if image_path.startswith('./'):
            image_path = image_path[2:]
        if platform == 'android':
            abs_path = os.path.join(self.user_data_dir, image_path)
            # 运行时添加的图片存在于 user_data_dir，返回绝对路径
            if os.path.exists(abs_path):
                return abs_path
            # 预打包图片在 APK assets 中，去掉 ./ 前缀让 resource_find 查找
            return image_path
        else:
            project_root = os.path.dirname(os.path.abspath(__file__))
            abs_path = os.path.join(project_root, image_path)
            if os.path.exists(abs_path):
                return abs_path
            return image_path

    def add_to_cart(self, product_id):
        """添加商品到购物车"""
        from kivy.clock import Clock

        product = self.db.get_product(product_id)
        if product:
            if product.stock <= 0:
                MDSnackbar(
                    MDLabel(text="商品库存不足", text_color=(0.9, 0.2, 0.2, 1))
                ).open()
                return False

            self.cart.add_item(product, 1)

            # 更新商品界面 购物车徽章（轻量级，同步执行）
            product_screen = self.screen_manager.get_screen("products")
            product_screen.update_badge_color_text(self.cart.item_count)

            # 购物车界面更新延迟到下一帧：
            # 1. 购物车页面大概率不在当前屏幕，不需要同步阻塞
            # 2. 避免在商品页面点击时同步重建大量 widget 导致卡顿
            def _update_cart_ui(dt):
                cart_screen = self.screen_manager.get_screen("cart")
                cart_screen.update_cart()
            Clock.schedule_once(_update_cart_ui, 0)

            # 显示成功消息
            MDSnackbar(
                MDLabel(text=f"已添加 {product.name} 到购物车",
                        theme_text_color="Custom",
                        text_color=(0.2, 0.8, 0.2, 1)),
                duration=2,
            ).open()
            return True
        return False

    def update_cart_item(self, product_id, quantity):
        """更新购物车商品数量"""
        product = self.db.get_product(product_id)
        if product and quantity > product.stock:
            MDSnackbar(
                MDLabel(text=f"库存不足，最多可购买 {product.stock} 件", text_color=(0.9, 0.2, 0.2, 1))
            ).open()
            return

        self.cart.update_quantity(product_id, quantity)
        cart_screen = self.screen_manager.get_screen("cart")
        cart_screen.update_cart()

    def update_cart_item_discount(self, product_id, discount_price):
        """更新购物车商品折扣价"""
        self.cart.update_discount_price(product_id, discount_price)
        cart_screen = self.screen_manager.get_screen("cart")
        cart_screen.update_cart()

    def remove_from_cart(self, product_id):
        """从购物车移除商品"""
        self.cart.remove_item(product_id)
        cart_screen = self.screen_manager.get_screen("cart")
        cart_screen.update_cart()

    def complete_order(self, order_data):
        """完成订单"""
        from screens.components.models import Order

        # 创建订单对象
        order = Order(
            order_id=order_data['order_id'],
            user_name=self.current_user['name'],
            user_phone=self.current_user['phone'],
            items=order_data['items'],
            subtotal=order_data['subtotal'],
            discount=order_data['discount'],
            total=order_data['total'],
            address=order_data['address'],
            payment_method=order_data['payment_method'],
            status="delivered",  # 待付款状态，已完成状态，后续根须需求更改
            created_at=order_data['order_time']
        )

        # 添加到订单管理器
        self.order_manager.add_order(order)

        # 更新商品库存
        for item in order_data['items']:
            product = self.db.get_product(item['product_id'])
            if product:
                # 扣减库存
                new_stock = product.stock - item['quantity']
                if new_stock < 0:
                    new_stock = 0
                """ 库存管理, 不更新库存量 """
                self.inventory_manager.update_product_stock(product.id, new_stock)

        # 清空购物车
        self.cart.clear()

        return order

    def on_start(self):
        """应用启动时执行"""
        # 设置初始屏幕
        self.show_login()
