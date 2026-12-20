// Copy this file to secrets.h (which is git-ignored) and fill it in.
#pragma once

#define WIFI_SSID      "your-wifi-name"
#define WIFI_PASSWORD  "your-wifi-password"

// Your deployed app, ending in /api/print-job
#define SERVER_URL     "https://your-app.example.com/api/print-job"

// Same value as the BRIEF_TOKEN environment variable on the server
#define BRIEF_TOKEN    "paste-the-same-random-token-here"

// The printer's IP on your home network (reserve it in your router so it never changes)
#define PRINTER_IP     "192.168.1.50"
#define PRINTER_PORT   9100
