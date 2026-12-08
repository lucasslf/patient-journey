"use client";

import { useEffect } from "react";

// Registers the static-shell service worker. It never caches API/clinical
// data. Updates activate promptly, but we do not force-reload an in-progress
// patient task; network-first navigation picks up the new shell next visit.
export default function RegisterSW() {
  useEffect(() => {
    if ("serviceWorker" in navigator) {
      navigator.serviceWorker
        .register("/sw.js")
        .then((registration) => registration.update())
        .catch(() => {
          // Without a service worker, the app still works online.
        });
    }
  }, []);

  return null;
}
