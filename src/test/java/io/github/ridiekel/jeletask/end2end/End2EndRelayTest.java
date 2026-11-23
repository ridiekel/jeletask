package io.github.ridiekel.jeletask.end2end;

import io.github.ridiekel.jeletask.MockingTeletaskTestSupport;
import org.junit.jupiter.api.Test;

@SuppressWarnings("resource")
class End2EndRelayTest extends MockingTeletaskTestSupport {
    @Test
    void relay() {
        // The toggle only turns the relay off when it is on, whatever state an earlier test left it in
        teletask().relay(10).ensureOn();
        ha().web().relay(10).shouldBeChecked();

        ha().web().relay(10).toggle();
        mqtt().expect().relay(10).lastStateMessage().toHave().state().off();
        ha().web().relay(10).toggle();
        mqtt().expect().relay(10).lastStateMessage().toHave().state().on();

        teletask().relay(10).turnOff();
        ha().web().relay(10)
                .shouldNotBeChecked()
                .shouldHaveIconStateOff()
                .shouldHaveLightIcon();

        teletask().relay(10).turnOn();
        ha().web().relay(10)
                .shouldBeChecked()
                .shouldHaveLightIcon()
                .shouldHaveIconStateOn();
    }

    @Test
    void relaySwitch() {
        // The toggle only turns the relay off when it is on, whatever state an earlier test left it in
        teletask().relay(11).ensureOn();
        ha().web().relay(11).shouldBeChecked();

        ha().web().relay(11).toggle();
        mqtt().expect().relay(11).lastStateMessage().toHave().state().off();
        ha().web().relay(11).toggle();
        mqtt().expect().relay(11).lastStateMessage().toHave().state().on();

        teletask().relay(11).turnOff();
        ha().web().relay(11)
                .shouldNotBeChecked()
                .shouldHaveSwitchIcon()
                .shouldHaveIconStateOff();

        teletask().relay(11).turnOn();
        ha().web().relay(11)
                .shouldBeChecked()
                .shouldHaveSwitchIcon()
                .shouldHaveIconStateOn();
    }

    @Test
    void relayBinarySensor() {
        teletask().relay(13).turnOff();
        ha().web().relay(13)
                .shouldHaveStateTextOff()
                .shouldHaveBinarySensorIcon()
                .shouldHaveIconStateOff();

        teletask().relay(13).turnOn();
        ha().web().relay(13)
                .shouldHaveStateTextOn()
                .shouldHaveBinarySensorIcon()
                .shouldHaveIconStateOn();
    }

    @Test
    void relayScene() {
        // Turning it off only reports a state when it is on, whatever state an earlier test left it in
        teletask().relay(12).ensureOn();
        teletask().relay(12).turnOff();
        mqtt().expect().relay(12).lastStateMessage().toHave().state().off();
        ha().web().relayScene(12).click();
        mqtt().expect().relay(12).lastStateMessage().toHave().state().on();
    }
}
