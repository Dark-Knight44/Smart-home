#include <Arduino.h>

#define RELAY_PIN 32

#include <WiFi.h>
#include <WebServer.h>
#include <LittleFS.h>

const char* ssid = "ESP32_AP";
const char* password = "@khil67!";

WebServer server(80);

void serveFile(const char* path, const char* contentType) {
    File file = LittleFS.open(path, "r");
    if (!file) {
        server.send(404, "text/plain", "File not found");
        return;
    }
    server.streamFile(file, contentType);
    file.close();
}

void handleOn() {
    digitalWrite(RELAY_PIN, HIGH);
    server.send(200, "text/plain", "ON");
}

void handleOff() {
    digitalWrite(RELAY_PIN, LOW);
    server.send(200, "text/plain", "OFF");
}

void handleState() {
    int state = digitalRead(RELAY_PIN);
    server.send(200, "text/plain", state == HIGH ? "ON" : "OFF");
}

void handleRoot() {
    serveFile("/index.html", "text/html");
}

void handleStyles() {
    serveFile("/styles.css", "text/css");
}

void handleScript() {
    serveFile("/app.js", "application/javascript");
}

void setup() {
    Serial.begin(115200);
    pinMode(RELAY_PIN, OUTPUT);
    digitalWrite(RELAY_PIN, HIGH);  // Relay OFF by default (active-low depending on module)

    // Mount LittleFS
    if (!LittleFS.begin(true)) {
        Serial.println("LittleFS Mount Failed");
        return;
    }
    Serial.println("LittleFS mounted successfully");

    // Start WiFi in Access Point mode
    WiFi.softAP(ssid, password);
    Serial.println("Access Point started");
    Serial.print("IP Address: ");
    Serial.println(WiFi.softAPIP());

    // Handle routes
    server.on("/", handleRoot);
    server.on("/styles.css", handleStyles);
    server.on("/app.js", handleScript);
    server.on("/on", handleOn);
    server.on("/off", handleOff);
    server.on("/state", handleState);

    server.begin();
    Serial.println("HTTP server started");
}

void loop() {
    server.handleClient();
}