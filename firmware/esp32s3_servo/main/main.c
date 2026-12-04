#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "sdkconfig.h"

#include "driver/gpio.h"
#include "driver/ledc.h"
#include "esp_event.h"
#include "esp_http_server.h"
#include "esp_log.h"
#include "esp_netif.h"
#include "esp_timer.h"
#include "esp_wifi.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "lwip/inet.h"
#include "lwip/sockets.h"
#include "nvs_flash.h"

#include "lwip/ip4_addr.h"

static const char *TAG = "ttcar";

#define WIFI_SSID CONFIG_TTCAR_WIFI_SSID
#define WIFI_PASS CONFIG_TTCAR_WIFI_PASSWORD
#define DISCOVERY_PORT 3333
#define DISCOVERY_INTERVAL_MS 1000
#define FIRMWARE_VERSION "0.4.0"

#define SERVO_GPIO         1
#define SERVO_MIN_ANGLE    70
#define SERVO_MAX_ANGLE    110
#define SERVO_MIN_US       500
#define SERVO_MAX_US       2500
#define SERVO_PERIOD_US    20000

#define MOTOR_INA_GPIO     4
#define MOTOR_INB_GPIO     5
#define MOTOR_PWM_FREQ     20000
#define MOTOR_PWM_RES      LEDC_TIMER_10_BIT
#define MOTOR_PWM_MAX      1023
#define MOTOR_START_PCT    CONFIG_TTCAR_MOTOR_START_PCT

static volatile int s_target_angle = 90;
static volatile int s_target_throttle = 0;
static volatile int s_angle = 90;
static volatile int s_throttle = 0;
static volatile int64_t s_last_cmd_us = 0;
static volatile int s_drive_pct = 0;
static volatile uint32_t s_ipv4_addr = 0;

static uint32_t angle_to_duty(int angle)
{
    if (angle < SERVO_MIN_ANGLE) {
        angle = SERVO_MIN_ANGLE;
    }
    if (angle > SERVO_MAX_ANGLE) {
        angle = SERVO_MAX_ANGLE;
    }
    uint32_t pulse_us = SERVO_MIN_US +
                        (uint32_t)(SERVO_MAX_US - SERVO_MIN_US) * angle / 180;
    uint32_t max_duty = (1u << 14) - 1u;
    return (uint32_t)((uint64_t)pulse_us * max_duty / SERVO_PERIOD_US);
}

static void servo_init(void)
{
    ledc_timer_config_t timer = {
        .speed_mode = LEDC_LOW_SPEED_MODE,
        .duty_resolution = LEDC_TIMER_14_BIT,
        .timer_num = LEDC_TIMER_0,
        .freq_hz = 50,
        .clk_cfg = LEDC_AUTO_CLK,
    };
    ESP_ERROR_CHECK(ledc_timer_config(&timer));

    ledc_channel_config_t channel = {
        .gpio_num = SERVO_GPIO,
        .speed_mode = LEDC_LOW_SPEED_MODE,
        .channel = LEDC_CHANNEL_0,
        .intr_type = LEDC_INTR_DISABLE,
        .timer_sel = LEDC_TIMER_0,
        .duty = angle_to_duty(90),
        .hpoint = 0,
    };
    ESP_ERROR_CHECK(ledc_channel_config(&channel));
}

static void servo_write(int angle)
{
    ledc_set_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_0, angle_to_duty(angle));
    ledc_update_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_0);
}

static void motor_init(void)
{
    ledc_timer_config_t timer = {
        .speed_mode = LEDC_LOW_SPEED_MODE,
        .duty_resolution = MOTOR_PWM_RES,
        .timer_num = LEDC_TIMER_1,
        .freq_hz = MOTOR_PWM_FREQ,
        .clk_cfg = LEDC_AUTO_CLK,
    };
    ESP_ERROR_CHECK(ledc_timer_config(&timer));

    ledc_channel_config_t ina = {
        .gpio_num = MOTOR_INA_GPIO,
        .speed_mode = LEDC_LOW_SPEED_MODE,
        .channel = LEDC_CHANNEL_1,
        .intr_type = LEDC_INTR_DISABLE,
        .timer_sel = LEDC_TIMER_1,
        .duty = 0,
        .hpoint = 0,
    };
    ledc_channel_config_t inb = ina;
    inb.channel = LEDC_CHANNEL_2;
    inb.gpio_num = MOTOR_INB_GPIO;
    ESP_ERROR_CHECK(ledc_channel_config(&ina));
    ESP_ERROR_CHECK(ledc_channel_config(&inb));
}

static void motor_write(int throttle)
{
    int mag = abs(throttle);
    int drive_pct = 0;
    if (mag > 0) {
        drive_pct = MOTOR_START_PCT + (100 - MOTOR_START_PCT) * mag / 100;
    }
    s_drive_pct = drive_pct;

    int duty = drive_pct * MOTOR_PWM_MAX / 100;
    uint32_t ina = 0;
    uint32_t inb = 0;

    if (throttle > 0) {
        inb = duty;
    } else if (throttle < 0) {
        ina = duty;
    }

    ledc_set_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_1, ina);
    ledc_set_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_2, inb);
    ledc_update_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_1);
    ledc_update_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_2);
}

static void control_task(void *arg)
{
    (void)arg;
    TickType_t last_wake = xTaskGetTickCount();

    for (;;) {
        int64_t now = esp_timer_get_time();
        if (now - s_last_cmd_us > 500000) {
            s_target_throttle = 0;
        }

        int target_angle = s_target_angle;
        int angle = s_angle;
        if (angle < target_angle) {
            angle += 3;
            if (angle > target_angle) {
                angle = target_angle;
            }
        } else if (angle > target_angle) {
            angle -= 3;
            if (angle < target_angle) {
                angle = target_angle;
            }
        }
        s_angle = angle;
        servo_write(angle);

        int target_throttle = s_target_throttle;
        int throttle = s_throttle;
        if (throttle < target_throttle) {
            throttle += 10;
            if (throttle > target_throttle) {
                throttle = target_throttle;
            }
        } else if (throttle > target_throttle) {
            throttle -= 10;
            if (throttle < target_throttle) {
                throttle = target_throttle;
            }
        }
        s_throttle = throttle;
        motor_write(throttle);

        vTaskDelayUntil(&last_wake, pdMS_TO_TICKS(20));
    }
}

static void apply_command(int angle, int throttle)
{
    if (angle < SERVO_MIN_ANGLE) {
        angle = SERVO_MIN_ANGLE;
    }
    if (angle > SERVO_MAX_ANGLE) {
        angle = SERVO_MAX_ANGLE;
    }
    if (throttle < -100) {
        throttle = -100;
    }
    if (throttle > 100) {
        throttle = 100;
    }
    s_target_angle = angle;
    s_target_throttle = throttle;
    s_last_cmd_us = esp_timer_get_time();
}

static void wifi_event_handler(void *arg, esp_event_base_t base, int32_t id, void *data)
{
    (void)arg;
    if (base == WIFI_EVENT && id == WIFI_EVENT_STA_START) {
        esp_wifi_connect();
    } else if (base == WIFI_EVENT && id == WIFI_EVENT_STA_DISCONNECTED) {
        s_target_throttle = 0;
        s_last_cmd_us = 0;
        s_ipv4_addr = 0;
        ESP_LOGW(TAG, "WiFi disconnected, retrying...");
        esp_wifi_connect();
    } else if (base == IP_EVENT && id == IP_EVENT_STA_GOT_IP) {
        ip_event_got_ip_t *event = (ip_event_got_ip_t *)data;
        s_ipv4_addr = event->ip_info.ip.addr;
        ESP_LOGI(TAG, "WiFi ready: http://" IPSTR "/", IP2STR(&event->ip_info.ip));
    }
}

static void wifi_init(void)
{
    if (strlen(WIFI_SSID) == 0) {
        ESP_LOGE(TAG, "Wi-Fi SSID is empty. Set it with idf.py menuconfig or build.ps1 -Ssid ...");
        return;
    }
    if (strlen(WIFI_PASS) < 8) {
        ESP_LOGE(TAG, "Wi-Fi password must contain at least 8 characters");
        return;
    }

    ESP_ERROR_CHECK(esp_netif_init());
    ESP_ERROR_CHECK(esp_event_loop_create_default());

    esp_netif_t *netif = esp_netif_create_default_wifi_sta();
    esp_netif_set_hostname(netif, "ttcar");

    wifi_init_config_t cfg = WIFI_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_wifi_init(&cfg));
    ESP_ERROR_CHECK(esp_event_handler_instance_register(WIFI_EVENT, ESP_EVENT_ANY_ID,
                                                        &wifi_event_handler, NULL, NULL));
    ESP_ERROR_CHECK(esp_event_handler_instance_register(IP_EVENT, IP_EVENT_STA_GOT_IP,
                                                        &wifi_event_handler, NULL, NULL));

    wifi_config_t wifi_cfg = {0};
    strncpy((char *)wifi_cfg.sta.ssid, WIFI_SSID, sizeof(wifi_cfg.sta.ssid) - 1);
    strncpy((char *)wifi_cfg.sta.password, WIFI_PASS, sizeof(wifi_cfg.sta.password) - 1);
    wifi_cfg.sta.threshold.authmode = WIFI_AUTH_WPA2_PSK;

    ESP_ERROR_CHECK(esp_wifi_set_mode(WIFI_MODE_STA));
    ESP_ERROR_CHECK(esp_wifi_set_config(WIFI_IF_STA, &wifi_cfg));
    ESP_ERROR_CHECK(esp_wifi_set_ps(WIFI_PS_NONE));
    ESP_ERROR_CHECK(esp_wifi_start());
}

static int build_identity_json(char *buffer, size_t size)
{
    if (s_ipv4_addr == 0) {
        return snprintf(
                buffer,
                size,
                "{\"service\":\"ttcar\",\"version\":1,\"name\":\"TT-Car\","
                "\"firmware\":\"" FIRMWARE_VERSION "\",\"port\":80,\"ws\":\"/ws\","
                "\"ip\":\"\"}");
    }
    esp_ip4_addr_t addr = {.addr = s_ipv4_addr};
    char ip_text[16];
    esp_ip4addr_ntoa(&addr, ip_text, sizeof(ip_text));
    return snprintf(
            buffer,
            size,
            "{\"service\":\"ttcar\",\"version\":1,\"name\":\"TT-Car\","
            "\"firmware\":\"" FIRMWARE_VERSION "\",\"port\":80,\"ws\":\"/ws\","
            "\"ip\":\"%s\"}",
            ip_text);
}

static void send_identity(int socket_fd, const struct sockaddr_in *destination)
{
    if (s_ipv4_addr == 0) {
        return;
    }
    char payload[192];
    int length = build_identity_json(payload, sizeof(payload));
    if (length <= 0 || length >= (int)sizeof(payload)) {
        return;
    }
    sendto(
            socket_fd,
            payload,
            length,
            0,
            (const struct sockaddr *)destination,
            sizeof(*destination));
}

static void discovery_task(void *arg)
{
    (void)arg;
    int socket_fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_IP);
    if (socket_fd < 0) {
        ESP_LOGE(TAG, "Unable to create discovery socket");
        vTaskDelete(NULL);
        return;
    }

    int enabled = 1;
    setsockopt(socket_fd, SOL_SOCKET, SO_REUSEADDR, &enabled, sizeof(enabled));
    setsockopt(socket_fd, SOL_SOCKET, SO_BROADCAST, &enabled, sizeof(enabled));
    struct timeval timeout = {.tv_sec = 0, .tv_usec = 250000};
    setsockopt(socket_fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));

    struct sockaddr_in local = {0};
    local.sin_family = AF_INET;
    local.sin_port = htons(DISCOVERY_PORT);
    local.sin_addr.s_addr = htonl(INADDR_ANY);
    if (bind(socket_fd, (struct sockaddr *)&local, sizeof(local)) < 0) {
        ESP_LOGE(TAG, "Unable to bind discovery UDP %d", DISCOVERY_PORT);
        close(socket_fd);
        vTaskDelete(NULL);
        return;
    }

    TickType_t last_broadcast = 0;
    char request[96];
    ESP_LOGI(TAG, "Discovery ready on UDP %d", DISCOVERY_PORT);

    for (;;) {
        struct sockaddr_in peer = {0};
        socklen_t peer_length = sizeof(peer);
        int length = recvfrom(
                socket_fd,
                request,
                sizeof(request) - 1,
                0,
                (struct sockaddr *)&peer,
                &peer_length);
        if (length > 0) {
            request[length] = '\0';
            if (strstr(request, "TTCAR_DISCOVER") != NULL) {
                send_identity(socket_fd, &peer);
            }
        }

        TickType_t now = xTaskGetTickCount();
        if (now - last_broadcast >= pdMS_TO_TICKS(DISCOVERY_INTERVAL_MS)) {
            struct sockaddr_in broadcast = {0};
            broadcast.sin_family = AF_INET;
            broadcast.sin_port = htons(DISCOVERY_PORT);
            broadcast.sin_addr.s_addr = htonl(INADDR_BROADCAST);
            send_identity(socket_fd, &broadcast);
            last_broadcast = now;
        }
        vTaskDelay(pdMS_TO_TICKS(20));
    }
}

extern const uint8_t index_html_start[] asm("_binary_index_html_start");
extern const uint8_t index_html_end[] asm("_binary_index_html_end");

static esp_err_t root_handler(httpd_req_t *req)
{
    httpd_resp_set_type(req, "text/html; charset=utf-8");
    httpd_resp_set_hdr(req, "Cache-Control", "no-store");
    return httpd_resp_send(req, (const char *)index_html_start,
                           index_html_end - index_html_start);
}

static esp_err_t status_handler(httpd_req_t *req)
{
    char buf[192];
    int len = snprintf(buf, sizeof(buf),
                       "{\"angle\":%d,\"targetAngle\":%d,\"throttle\":%d,"
                       "\"targetThrottle\":%d,\"drivePct\":%d,\"cmdAgeMs\":%lld}",
                       s_angle, s_target_angle, s_throttle, s_target_throttle,
                       s_drive_pct,
                       (long long)((esp_timer_get_time() - s_last_cmd_us) / 1000));
    httpd_resp_set_type(req, "application/json");
    httpd_resp_set_hdr(req, "Cache-Control", "no-store");
    return httpd_resp_send(req, buf, len);
}

static esp_err_t identity_handler(httpd_req_t *req)
{
    char buf[192];
    int len = build_identity_json(buf, sizeof(buf));
    httpd_resp_set_type(req, "application/json");
    httpd_resp_set_hdr(req, "Cache-Control", "no-store");
    return httpd_resp_send(req, buf, len);
}

static esp_err_t ws_handler(httpd_req_t *req)
{
    if (req->method == HTTP_GET) {
        s_last_cmd_us = esp_timer_get_time();
        return ESP_OK;
    }

    httpd_ws_frame_t frame = {0};
    frame.type = HTTPD_WS_TYPE_TEXT;
    esp_err_t ret = httpd_ws_recv_frame(req, &frame, 0);
    if (ret != ESP_OK) {
        return ret;
    }
    if (frame.len == 0) {
        return ESP_OK;
    }
    if (frame.len > 63) {
        return ESP_ERR_INVALID_SIZE;
    }

    uint8_t payload[64] = {0};
    frame.payload = payload;
    ret = httpd_ws_recv_frame(req, &frame, frame.len);
    if (ret != ESP_OK) {
        return ret;
    }
    if (frame.type != HTTPD_WS_TYPE_TEXT) {
        return ESP_OK;
    }

    if (strcmp((char *)payload, "STOP") == 0) {
        s_target_throttle = 0;
        s_last_cmd_us = esp_timer_get_time();
        return ESP_OK;
    }

    int angle = 0;
    int throttle = 0;
    if (sscanf((char *)payload, "A%d,T%d", &angle, &throttle) == 2) {
        apply_command(angle, throttle);
    }
    return ESP_OK;
}

static httpd_handle_t start_http_server(void)
{
    httpd_config_t config = HTTPD_DEFAULT_CONFIG();
    config.max_uri_handlers = 8;
    config.lru_purge_enable = true;
    config.stack_size = 8192;

    httpd_handle_t server = NULL;
    ESP_ERROR_CHECK(httpd_start(&server, &config));

    httpd_uri_t root = {
        .uri = "/",
        .method = HTTP_GET,
        .handler = root_handler,
        .user_ctx = NULL,
    };
    httpd_uri_t status = {
        .uri = "/api/status",
        .method = HTTP_GET,
        .handler = status_handler,
        .user_ctx = NULL,
    };
    httpd_uri_t identity = {
        .uri = "/api/identity",
        .method = HTTP_GET,
        .handler = identity_handler,
        .user_ctx = NULL,
    };
    httpd_uri_t ws = {
        .uri = "/ws",
        .method = HTTP_GET,
        .handler = ws_handler,
        .user_ctx = NULL,
        .is_websocket = true,
        .handle_ws_control_frames = false,
    };
    ESP_ERROR_CHECK(httpd_register_uri_handler(server, &root));
    ESP_ERROR_CHECK(httpd_register_uri_handler(server, &status));
    ESP_ERROR_CHECK(httpd_register_uri_handler(server, &identity));
    ESP_ERROR_CHECK(httpd_register_uri_handler(server, &ws));
    return server;
}

void app_main(void)
{
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_ERROR_CHECK(nvs_flash_erase());
        ESP_ERROR_CHECK(nvs_flash_init());
    }

    servo_init();
    motor_init();
    servo_write(90);
    motor_write(0);
    s_last_cmd_us = esp_timer_get_time();

    wifi_init();
    start_http_server();

    xTaskCreatePinnedToCore(control_task, "car_control", 4096, NULL, 6, NULL, 1);
    xTaskCreatePinnedToCore(discovery_task, "car_discovery", 4096, NULL, 3, NULL, 0);
    ESP_LOGI(TAG, "car ready: DHCP + UDP discovery %d", DISCOVERY_PORT);
}
