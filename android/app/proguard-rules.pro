# proguard-android-optimize.txt 已保留 @JavascriptInterface 方法名及运行时注解，
# 也保留 MPVLib 和 native 方法的 JNI 名称。桥接类的其他成员仍可压缩、混淆。

# 用对应版本的 mapping.txt 还原崩溃行号，包内不暴露源码文件名。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
