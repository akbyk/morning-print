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

// Telegram bot: create one by messaging @BotFather on Telegram (/newbot) and paste its token here.
#define TELEGRAM_BOT_TOKEN "123456789:paste-your-bot-token-here"
// Your chat id. Leave "0", flash, and message the bot: it replies with your id.
// Put that number here (in quotes) and flash again. Only this chat can print.
#define TELEGRAM_CHAT_ID   "0"

// Proving Grounds (optional): the MQTT broker the game app sends print jobs through.
// EMQX Cloud Serverless (free) → your deployment → Access Control → Authentication:
// make a user just for the ESP32. The address is on the deployment's Overview page.
// Leave MQTT_URI as "" to keep game printing off.
#define MQTT_URI       "mqtts://your-deployment.ala.eu-central-1.emqxsl.com:8883"
#define MQTT_USERNAME  "esp32"
#define MQTT_PASSWORD  "the-esp32-user-password"
