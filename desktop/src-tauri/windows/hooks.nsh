; Tauri NSIS hooks. Kön is Bluetooth-only after 0.5.5: remove the inbound firewall rule that
; 0.5.x installers added for the old Wi-Fi link (no-op when it is not there).
!macro NSIS_HOOK_POSTINSTALL
  nsExec::Exec 'netsh advfirewall firewall delete rule name="Kon" program="$INSTDIR\Kon.exe"'
!macroend

!macro NSIS_HOOK_PREUNINSTALL
  nsExec::Exec 'netsh advfirewall firewall delete rule name="Kon" program="$INSTDIR\Kon.exe"'
!macroend
