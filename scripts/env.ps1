# Ambiente de build, só para o processo atual (nada é alterado no Windows).
$env:JAVA_HOME = 'D:\Dev\Ferramentas\jdk-21.0.13.1+2'
$env:ANDROID_HOME = 'D:\Dev\Ferramentas\android-sdk'
$env:ANDROID_USER_HOME = 'D:\Dev\Cache\android-user'
$env:ANDROID_AVD_HOME = 'D:\Dev\Cache\android-avd'
$env:GRADLE_USER_HOME = 'D:\Dev\Cache\gradle'
$env:Path = "$env:JAVA_HOME\bin;D:\Dev\Ferramentas\gradle-9.9.4\bin;$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\emulator;$env:ANDROID_HOME\cmdline-tools\latest\bin;$env:Path"
