import sys
import os
from pathlib import Path

# 平台判断：Android 运行时 python-for-android 会注入 ANDROID_ARGUMENT 环境变量
_IS_ANDROID = 'ANDROID_ARGUMENT' in os.environ

# 仅在 PC 端启用中文输入法支持（Android 端保持原有行为不变）
if not _IS_ANDROID:
    # 让 SDL2 显示 IME 候选词 UI（拼音/五笔等必需）
    os.environ['SDL_IME_SHOW_UI'] = '1'

# 必须在任何 kivy 模块导入前完成配置
from kivy.config import Config
# PC 端窗口设为 360×800 像素，density=1.0，与手机端 360dp 有效宽度一致
Config.set('graphics', 'width', '360')
Config.set('graphics', 'height', '800')
Config.set('graphics', 'resizable', '0')

if not _IS_ANDROID:
    # 使用系统键盘/输入法（支持中文输入，禁用 Kivy 内置虚拟键盘）
    Config.set('kivy', 'keyboard_mode', 'system')

cur_dir = Path(__file__).parent  # current directory
sys.path.extend([str(cur_dir.parent.parent), str(cur_dir.parent), str(cur_dir)])


from app import ShoppingCartApp

if __name__ == '__main__':
    ShoppingCartApp().run()
