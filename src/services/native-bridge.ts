import { App as CapApp } from '@capacitor/app';
import { StatusBar, Style } from '@capacitor/status-bar';
import { Capacitor } from '@capacitor/core';
import { isTauriRuntime } from './platform-bridge';

export function isAndroidNative(): boolean {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
}

export function isDesktopTauri(): boolean {
  return isTauriRuntime();
}

export async function configureNativeStatusBar(theme: 'light' | 'dark' | 'sepia') {
  // Update browser/PWA theme-color meta tag on all platforms
  if (typeof document !== 'undefined') {
    const metaTheme = document.querySelector('meta[name="theme-color"]');
    if (metaTheme) {
      metaTheme.setAttribute(
        'content',
        theme === 'dark' ? '#121214' : theme === 'sepia' ? '#f4ebd0' : '#ffffff'
      );
    }
  }

  if (!Capacitor.isNativePlatform()) return;

  try {
    await StatusBar.setOverlaysWebView({ overlay: false });

    if (theme === 'dark') {
      await StatusBar.setStyle({ style: Style.Dark });
      await StatusBar.setBackgroundColor({ color: '#18181b' });
    } else if (theme === 'sepia') {
      await StatusBar.setStyle({ style: Style.Light });
      await StatusBar.setBackgroundColor({ color: '#f4ebd0' });
    } else {
      await StatusBar.setStyle({ style: Style.Light });
      await StatusBar.setBackgroundColor({ color: '#ffffff' });
    }
  } catch (err) {
    console.warn('Failed to configure native status bar:', err);
  }
}

export function registerAndroidBackButton(onBack: () => boolean) {
  if (!Capacitor.isNativePlatform()) return () => {};

  const handle = CapApp.addListener('backButton', () => {
    const wasHandled = onBack();
    if (!wasHandled) {
      CapApp.exitApp();
    }
  });

  return () => {
    handle.then((sub) => sub.remove()).catch(() => {});
  };
}
