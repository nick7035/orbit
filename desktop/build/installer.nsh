; Remove the orbit:// link when the app is uninstalled (kept during updates).
; The app registers it by itself when it starts (src/main.js, registerAppLink).
!macro customUnInstall
  ${ifNot} ${isUpdated}
    DeleteRegKey HKCU "Software\Classes\orbit"
  ${endIf}
!macroend
