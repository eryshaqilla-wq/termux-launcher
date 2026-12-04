/*
 * termux-input-fast.c - Safe ephemeral /dev/uinput injector for Android.
 * Creates a temporary virtual touch/key device, sends events, and destroys it.
 * Zero system partition modification.
 */
#include <errno.h>
#include <fcntl.h>
#include <linux/uinput.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static void emit(int fd, int type, int code, int val) {
    struct input_event ie;
    memset(&ie, 0, sizeof(ie));
    ie.type = type;
    ie.code = code;
    ie.value = val;
    write(fd, &ie, sizeof(ie));
}

static int setup_touch(int w, int h) {
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) return -1;

    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_KEYBIT, BTN_TOUCH);
    ioctl(fd, UI_SET_EVBIT, EV_ABS);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_SLOT);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_X);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_Y);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_PRESSURE);
    ioctl(fd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);

    struct uinput_abs_setup abs_x = {0}, abs_y = {0}, abs_tid = {0}, abs_p = {0};
    abs_x.code = ABS_MT_POSITION_X;
    abs_x.absinfo.minimum = 0;
    abs_x.absinfo.maximum = w - 1;
    ioctl(fd, UI_ABS_SETUP, &abs_x);

    abs_y.code = ABS_MT_POSITION_Y;
    abs_y.absinfo.minimum = 0;
    abs_y.absinfo.maximum = h - 1;
    ioctl(fd, UI_ABS_SETUP, &abs_y);

    abs_tid.code = ABS_MT_TRACKING_ID;
    abs_tid.absinfo.minimum = 0;
    abs_tid.absinfo.maximum = 65535;
    ioctl(fd, UI_ABS_SETUP, &abs_tid);

    abs_p.code = ABS_MT_PRESSURE;
    abs_p.absinfo.minimum = 0;
    abs_p.absinfo.maximum = 255;
    ioctl(fd, UI_ABS_SETUP, &abs_p);

    struct uinput_setup usetup;
    memset(&usetup, 0, sizeof(usetup));
    usetup.id.bustype = BUS_VIRTUAL;
    usetup.id.vendor = 0x18D1;
    usetup.id.product = 0x4EE7;
    snprintf(usetup.name, UINPUT_MAX_NAME_SIZE, "fusion-touch");
    ioctl(fd, UI_DEV_SETUP, &usetup);
    ioctl(fd, UI_DEV_CREATE);
    usleep(80000);
    return fd;
}

static int setup_key(int keycode) {
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) return -1;
    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_KEYBIT, keycode);
    struct uinput_setup usetup;
    memset(&usetup, 0, sizeof(usetup));
    usetup.id.bustype = BUS_VIRTUAL;
    usetup.id.vendor = 0x18D1;
    usetup.id.product = 0x4EE8;
    snprintf(usetup.name, UINPUT_MAX_NAME_SIZE, "fusion-key");
    ioctl(fd, UI_DEV_SETUP, &usetup);
    ioctl(fd, UI_DEV_CREATE);
    usleep(80000);
    return fd;
}

static void destroy_dev(int fd) {
    usleep(30000);
    ioctl(fd, UI_DEV_DESTROY);
    close(fd);
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "Usage: termux-input-fast <tap x y [w h] | swipe x1 y1 x2 y2 [ms w h] | key code>\n");
        return 1;
    }
    const char *mode = argv[1];
    if (strcmp(mode, "tap") == 0 && argc >= 4) {
        int x = atoi(argv[2]), y = atoi(argv[3]);
        int w = argc >= 5 ? atoi(argv[4]) : 1080;
        int h = argc >= 6 ? atoi(argv[5]) : 2400;
        int fd = setup_touch(w, h);
        if (fd < 0) { perror("uinput"); return 2; }
        emit(fd, EV_ABS, ABS_MT_SLOT, 0);
        emit(fd, EV_ABS, ABS_MT_TRACKING_ID, 1);
        emit(fd, EV_ABS, ABS_MT_POSITION_X, x);
        emit(fd, EV_ABS, ABS_MT_POSITION_Y, y);
        emit(fd, EV_ABS, ABS_MT_PRESSURE, 80);
        emit(fd, EV_KEY, BTN_TOUCH, 1);
        emit(fd, EV_SYN, SYN_REPORT, 0);
        usleep(45000);
        emit(fd, EV_ABS, ABS_MT_TRACKING_ID, -1);
        emit(fd, EV_KEY, BTN_TOUCH, 0);
        emit(fd, EV_SYN, SYN_REPORT, 0);
        destroy_dev(fd);
        printf("{\"status\":\"ok\",\"mode\":\"raw_tap\",\"x\":%d,\"y\":%d}\n", x, y);
        return 0;
    } else if (strcmp(mode, "swipe") == 0 && argc >= 6) {
        int x1 = atoi(argv[2]), y1 = atoi(argv[3]);
        int x2 = atoi(argv[4]), y2 = atoi(argv[5]);
        int ms = argc >= 7 ? atoi(argv[6]) : 250;
        int w = argc >= 8 ? atoi(argv[7]) : 1080;
        int h = argc >= 9 ? atoi(argv[8]) : 2400;
        if (ms < 50) ms = 50;
        int steps = ms / 12;
        if (steps < 5) steps = 5;
        int fd = setup_touch(w, h);
        if (fd < 0) { perror("uinput"); return 2; }
        emit(fd, EV_ABS, ABS_MT_SLOT, 0);
        emit(fd, EV_ABS, ABS_MT_TRACKING_ID, 1);
        emit(fd, EV_ABS, ABS_MT_POSITION_X, x1);
        emit(fd, EV_ABS, ABS_MT_POSITION_Y, y1);
        emit(fd, EV_ABS, ABS_MT_PRESSURE, 80);
        emit(fd, EV_KEY, BTN_TOUCH, 1);
        emit(fd, EV_SYN, SYN_REPORT, 0);
        for (int i = 1; i <= steps; i++) {
            usleep((ms * 1000) / steps);
            int cx = x1 + ((x2 - x1) * i) / steps;
            int cy = y1 + ((y2 - y1) * i) / steps;
            emit(fd, EV_ABS, ABS_MT_POSITION_X, cx);
            emit(fd, EV_ABS, ABS_MT_POSITION_Y, cy);
            emit(fd, EV_SYN, SYN_REPORT, 0);
        }
        emit(fd, EV_ABS, ABS_MT_TRACKING_ID, -1);
        emit(fd, EV_KEY, BTN_TOUCH, 0);
        emit(fd, EV_SYN, SYN_REPORT, 0);
        destroy_dev(fd);
        printf("{\"status\":\"ok\",\"mode\":\"raw_swipe\"}\n");
        return 0;
    } else if (strcmp(mode, "key") == 0 && argc >= 3) {
        int kc = atoi(argv[2]);
        int fd = setup_key(kc);
        if (fd < 0) { perror("uinput"); return 2; }
        emit(fd, EV_KEY, kc, 1);
        emit(fd, EV_SYN, SYN_REPORT, 0);
        usleep(35000);
        emit(fd, EV_KEY, kc, 0);
        emit(fd, EV_SYN, SYN_REPORT, 0);
        destroy_dev(fd);
        printf("{\"status\":\"ok\",\"mode\":\"raw_key\",\"code\":%d}\n", kc);
        return 0;
    }
    fprintf(stderr, "Invalid arguments\n");
    return 1;
}
