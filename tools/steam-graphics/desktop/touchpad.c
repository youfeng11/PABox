// SPDX-License-Identifier: MIT
// Xvfb module for PABox. The server owns the device and recreates it on reset.
#include <xorg-server.h>
#include <inputstr.h>
#include <exevents.h>
#include <extension.h>
#include <xserver-properties.h>

static void control(DeviceIntPtr device, PtrCtrl *ctrl) {
    (void)device;
    (void)ctrl;
}

static int pointer_proc(DeviceIntPtr device, int what) {
    if (what == DEVICE_INIT) {
        CARD8 buttons[] = {0, 1, 2, 3, 4, 5, 6, 7};
        Atom labels[7] = {0};
        Atom axes[] = {
            XIGetKnownProperty(AXIS_LABEL_PROP_REL_X),
            XIGetKnownProperty(AXIS_LABEL_PROP_REL_Y),
            XIGetKnownProperty(AXIS_LABEL_PROP_REL_HWHEEL),
            XIGetKnownProperty(AXIS_LABEL_PROP_REL_WHEEL),
        };
        // XTEST accepts integers. One unit is 1/16 of a Chromium scroll pixel.
        if (!InitPointerDeviceStruct(&device->public, buttons, 7, labels, control,
                                     GetMotionHistorySize(), 4, axes) ||
            !SetScrollValuator(device, 2, SCROLL_TYPE_HORIZONTAL, 120 * 16, SCROLL_FLAG_NONE) ||
            !SetScrollValuator(device, 3, SCROLL_TYPE_VERTICAL, 120 * 16, SCROLL_FLAG_NONE))
            return BadAlloc;
    } else if (what == DEVICE_ON || what == DEVICE_OFF) {
        device->public.on = what == DEVICE_ON;
    }
    return Success;
}

static Bool attach(ClientPtr client, void *data) {
    (void)client;
    (void)data;
    DeviceIntPtr device = AddInputDevice(serverClient, pointer_proc, FALSE);
    if (!device)
        return TRUE;
    AssignTypeAndName(device, MakeAtom(XI_TOUCHPAD, sizeof(XI_TOUCHPAD) - 1, TRUE), "PABox Touchpad");
    if (ActivateDevice(device, FALSE) != Success || !EnableDevice(device, FALSE))
        RemoveDevice(device, FALSE);
    return TRUE;
}

static void initialize(void) {
    // Extension initialization precedes InitCoreDevices. Wait for the first dispatch.
    QueueWorkProc(attach, NULL, NULL);
}

__attribute__((constructor)) static void register_module(void) {
    static const ExtensionModule module = {initialize, "PABox Touchpad", NULL};
    LoadExtensionList(&module, 1, FALSE);
}
