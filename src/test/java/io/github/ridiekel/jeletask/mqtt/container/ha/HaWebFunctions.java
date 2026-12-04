package io.github.ridiekel.jeletask.mqtt.container.ha;

import com.codeborne.selenide.ClickOptions;
import com.codeborne.selenide.Condition;
import com.codeborne.selenide.Selectors;
import com.codeborne.selenide.SelenideElement;
import io.github.ridiekel.jeletask.client.builder.composer.config.statecalculator.InputStateCalculator;
import io.github.ridiekel.jeletask.client.spec.CentralUnit;
import io.github.ridiekel.jeletask.client.spec.ComponentSpec;
import io.github.ridiekel.jeletask.client.spec.Function;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;
import org.openqa.selenium.Keys;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;

public class HaWebFunctions {

    private final CentralUnit centralUnit;

    public HaWebFunctions(CentralUnit centralUnit) {
        this.centralUnit = centralUnit;
    }

    public HaOnOffWebElementFunctions relay(int number) {
        return new HaOnOffWebElementFunctions(centralUnit, Function.RELAY, number);
    }

    public HaOnOffWebElementFunctions localmood(int number) {
        return new HaOnOffWebElementFunctions(centralUnit, Function.LOCMOOD, number);
    }

    public HaOnOffWebElementFunctions generalmood(int number) {
        return new HaOnOffWebElementFunctions(centralUnit, Function.GENMOOD, number);
    }

    public HaSceneWebElementFunctions generalmoodScene(int number) {
        return new HaSceneWebElementFunctions(centralUnit, Function.GENMOOD, number);
    }

    public HaSceneWebElementFunctions relayScene(int number) {
        return new HaSceneWebElementFunctions(centralUnit, Function.RELAY, number);
    }

    public HaSceneWebElementFunctions localmoodScene(int number) {
        return new HaSceneWebElementFunctions(centralUnit, Function.LOCMOOD, number);
    }

    public HaSceneWebElementFunctions flagScene(int number) {
        return new HaSceneWebElementFunctions(centralUnit, Function.FLAG, number);
    }

    public HaOnOffWebElementFunctions condition(int number) {
        return new HaOnOffWebElementFunctions(centralUnit, Function.COND, number);
    }

    public HaMotorWebElementFunctions motor(int number) {
        return new HaMotorWebElementFunctions(centralUnit, Function.MOTOR, number);
    }

    public HaInputWebElementFunctions input(int number) {
        return new HaInputWebElementFunctions(centralUnit, Function.INPUT, number);
    }

    public HaSensorWebElementFunctions sensor(int number) {
        return new HaSensorWebElementFunctions(centralUnit, Function.SENSOR, number);
    }

    public HaOnOffWebElementFunctions flag(int number) {
        return new HaOnOffWebElementFunctions(centralUnit, Function.FLAG, number);
    }

    public HaDimmerWebElementFunctions dimmer(int number) {
        return new HaDimmerWebElementFunctions(centralUnit, Function.DIMMER, number);
    }

    public static class HaMotorWebElementFunctions extends HaOnOffWebElementFunctionsSupport<HaMotorWebElementFunctions> {
        private static final Duration MOTOR_RUN_TIMEOUT = Duration.ofSeconds(20);

        public HaMotorWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }

        // Since Home Assistant 2026.12 the cover dialog draws its own control instead of an ha-control-slider:
        //<ha-state-control-cover><div class="control interactive" role="slider" tabindex="0" aria-label="Position" aria-valuemin="0" aria-valuemax="100" aria-valuenow="44" aria-orientation="vertical"><svg ...></svg></div></ha-state-control-cover>
        protected SelenideElement sliderElement() {
            return $(Selectors.shadowDeepCss("more-info-content ha-state-control-cover div.control[role='slider']"));
        }

        public HaMotorWebElementFunctions shouldHaveValidSliderRange() {
            this.sliderElement().shouldHave(Condition.attribute("aria-valuemin", "0"));
            this.sliderElement().shouldHave(Condition.attribute("aria-valuemax", "100"));
            return this.self();
        }

        public HaMotorWebElementFunctions shouldHaveSliderState(String value) {
            this.sliderElement().shouldHave(Condition.attribute("aria-valuenow", value));
            return this.self();
        }

        /**
         * Waits for a run to end: a full run takes five seconds, and a slow machine needs more on top of that.
         */
        public HaMotorWebElementFunctions shouldEndAtSliderState(String value) {
            this.sliderElement().shouldHave(Condition.attribute("aria-valuenow", value), MOTOR_RUN_TIMEOUT);
            return this.self();
        }

        /**
         * Moves a closed motor (position 0) to 44 with the keyboard: a click on the control sets the position the
         * drawn cover shape puts under the pointer, the keys step exactly (shift+arrow is 10, arrow is 1). The control
         * sends the value half a second after the last key.
         */
        public HaMotorWebElementFunctions slideToValue44() {
            SelenideElement element = this.sliderElement().shouldHave(Condition.attribute("aria-valuenow", "0"));

            for (int i = 0; i < 4; i++) {
                element.sendKeys(Keys.chord(Keys.SHIFT, Keys.ARROW_UP));
            }
            for (int i = 0; i < 4; i++) {
                element.sendKeys(Keys.ARROW_UP);
            }

            return this.self();
        }
    }

    public static class HaDimmerWebElementFunctions extends HaOnOffWebElementFunctionsSupport<HaDimmerWebElementFunctions> {
        public HaDimmerWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }

        //<ha-control-slider vertical="" min="1" max="100" aria-label="Brightness" style="--control-slider-color: var(--state-light-on-color, var(--state-light-active-color, var(--state-active-color))); --control-slider-background: var(--state-light-on-color, var(--state-light-active-color, var(--state-active-color)));" role="slider" tabindex="0" aria-valuemin="1" aria-valuemax="100" aria-orientation="vertical" aria-valuenow="44"> </ha-control-slider>
        protected SelenideElement sliderElement() {
            return $(Selectors.shadowDeepCss("more-info-content ha-control-slider"));
        }

        public HaDimmerWebElementFunctions shouldHaveValidSliderRange() {
            this.sliderElement().shouldHave(Condition.attribute("min", "1"));
            this.sliderElement().shouldHave(Condition.attribute("max", "100"));
            return this.self();
        }

        public HaDimmerWebElementFunctions shouldHaveSliderState(String value) {
            this.sliderElement().shouldHave(Condition.attribute("aria-valuenow", value));
            return this.self();
        }

        /**
         * An off light has no brightness. Up to Home Assistant 2026.11 the slider showed its minimum (1) for that,
         * since 2026.12 it leaves aria-valuenow out.
         */
        public HaDimmerWebElementFunctions shouldHaveNoSliderState() {
            this.sliderElement().shouldNotHave(Condition.attribute("aria-valuenow"));
            return this.self();
        }

        public HaDimmerWebElementFunctions slideToValue45() {
            SelenideElement element = this.sliderElement();

            element.click(ClickOptions.withOffset(20, 20));

            return this.self();
        }
    }

    public static class HaWebElementFunctions<F extends HaWebElementFunctions<F>> {
        private static final Map<Function, java.util.function.Function<ComponentSpec, String>> FUNTION_TO_ROWTYPE = Map.of(
                Function.DIMMER, c -> "hui-toggle-entity-row",
                Function.RELAY, onOffElementSelector(),
                Function.FLAG, onOffElementSelector(),
                Function.GENMOOD, onOffElementSelector(),
                Function.LOCMOOD, onOffElementSelector(),
                Function.TIMEDMOOD, onOffElementSelector(),
                Function.MOTOR, c -> "hui-cover-entity-row",
                Function.COND, c -> "hui-simple-entity-row",
                Function.SENSOR, c -> "hui-sensor-entity-row",
                Function.INPUT, c -> "hui-sensor-entity-row"
        );

        private static java.util.function.@NotNull Function<ComponentSpec, String> onOffElementSelector() {
            return c -> switch (Objects.toString(c.getType(), "")) {
                case "scene" -> "hui-scene-entity-row";
                case "binary_sensor" -> "hui-simple-entity-row";
                default -> "hui-toggle-entity-row";
            };
        }

        protected final int index;
        protected final CentralUnit centralUnit;
        protected final String baseCss;

        public HaWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            this.centralUnit = centralUnit;
            this.baseCss = FUNTION_TO_ROWTYPE.get(function).apply(centralUnit.getComponent(function, number)) + " ";
            this.index = getIndexOf(function, number);
        }

        protected int getIndexOf(Function function, int number) {
            String elementToFind = baseCss + "div[title]";
            String description = this.centralUnit.getComponent(function, number).getDescription();

            List<@Nullable String> titles = $$(Selectors.shadowDeepCss(elementToFind))
                    .attributes("title");

            int found = titles.indexOf(description);

            if (found < 0) {
                throw new IllegalStateException(String.format("'%s' not found in: '%s' - List of possible values: %n%s", description, elementToFind, titles.stream().map(s -> String.format("\t'%s'", s)).collect(Collectors.joining("\n"))));
            }

            return found;
        }

        @SuppressWarnings("unchecked")
        public F self() {
            return (F) this;
        }

        protected SelenideElement popupStateTextElement() {
            return $(Selectors.shadowDeepCss("more-info-content ha-more-info-state-header p.state"));
        }

        public F shouldHaveHeaderStateText(String text) {
            this.popupStateTextElement().shouldHave(Condition.text(text));
            return this.self();
        }

        protected SelenideElement iconElement() {
            return $$(Selectors.shadowDeepCss(baseCss + "ha-state-icon")).get(index);
        }

        protected SelenideElement titleElement() {
            return $$(Selectors.shadowDeepCss(baseCss + "div[title]")).get(index);
        }

        protected SelenideElement closeButtonElement() {
            return $(Selectors.shadowDeepCss("ha-more-info-dialog ha-icon-button[slot='headerNavigationIcon']"));
        }

        public void openDetails() {
            this.titleElement().click();
        }

        public void closeDetails() {
            this.closeButtonElement().click();
        }

        public F shouldHaveLightIcon() {
            this.iconElement().shouldHave(Condition.attribute("data-domain", "light"));
            return this.self();
        }

        public F shouldHaveSwitchIcon() {
            this.iconElement().shouldHave(Condition.attribute("data-domain", "switch"));
            return this.self();
        }

        public F shouldHaveBinarySensorIcon() {
            this.iconElement().shouldHave(Condition.attribute("data-domain", "binary_sensor"));
            return this.self();
        }

        public F shouldHaveSensorIcon() {
            this.iconElement().shouldHave(Condition.attribute("data-domain", "sensor"));
            return this.self();
        }
    }

    public static class HaOnOffWebElementFunctions extends HaOnOffWebElementFunctionsSupport<HaOnOffWebElementFunctions> {
        public HaOnOffWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }
    }

    public static class HaSceneWebElementFunctions extends HaWebElementFunctions<HaSceneWebElementFunctions> {
        public HaSceneWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }

        protected SelenideElement controlElement() {
            return $$(Selectors.shadowDeepCss(baseCss + "ha-button")).get(index);
        }

        public void click() {
            this.controlElement().click();
        }
    }

    public static class HaOnOffWebElementFunctionsSupport<F extends HaOnOffWebElementFunctionsSupport<F>> extends HaWebElementFunctions<F> {
        public HaOnOffWebElementFunctionsSupport(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }

        protected SelenideElement controlElement() {
            return $$(Selectors.shadowDeepCss(baseCss + "input")).get(index);
        }

        // The checkbox input of ha-switch is covered by its own control/thumb parts, so click the switch itself
        protected SelenideElement switchElement() {
            return $$(Selectors.shadowDeepCss(baseCss + "ha-switch")).get(index);
        }

        protected SelenideElement textElement() {
            return $$(Selectors.shadowDeepCss(baseCss)).get(index);
        }

        public void toggle() {
            this.switchElement().click();
        }

        public F shouldBeChecked() {
            this.controlElement().shouldHave(Condition.attribute("checked", "true"));
            return this.self();
        }

        public F shouldNotBeChecked() {
            this.controlElement().shouldHave(Condition.attribute("checked", ""));
            return this.self();
        }

        public F shouldHaveStateTextOn() {
            this.textElement().shouldHave(Condition.text("On"));
            return this.self();
        }

        public F shouldHaveStateTextOff() {
            this.textElement().shouldHave(Condition.text("Off"));
            return this.self();
        }

        public F shouldHaveIconStateOn() {
            this.iconElement().shouldHave(Condition.attribute("data-state", "on"));
            return this.self();
        }

        public F shouldHaveIconStateOff() {
            this.iconElement().shouldHave(Condition.attribute("data-state", "off"));
            return this.self();
        }
    }

    public static class HaSensorWebElementFunctions extends HaWebElementFunctions<HaSensorWebElementFunctions> {
        public HaSensorWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }

        protected SelenideElement textElement() {
            return $$(Selectors.shadowDeepCss(baseCss)).get(index);
        }

        public HaSensorWebElementFunctions shouldHaveState(String value) {
            this.textElement().shouldHave(Condition.text(value));
            return this.self();
        }
    }

    public static class HaInputWebElementFunctions extends HaWebElementFunctions<HaInputWebElementFunctions> {
        public HaInputWebElementFunctions(CentralUnit centralUnit, Function function, int number) {
            super(centralUnit, function, number);
        }

        protected SelenideElement textElement() {
            return $$(Selectors.shadowDeepCss(baseCss)).get(index);
        }

        public HaInputWebElementFunctions shouldHaveStateTextOpen() {
            this.textElement().shouldHave(Condition.text(InputStateCalculator.ValidInputState.OPEN.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveStateTextShortPress() {
            this.textElement().shouldHave(Condition.text(InputStateCalculator.ValidInputState.SHORT_PRESS.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveStateTextClosed() {
            this.textElement().shouldHave(Condition.text(InputStateCalculator.ValidInputState.CLOSED.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveStateTextNotPressed() {
            this.textElement().shouldHave(Condition.text(InputStateCalculator.ValidInputState.NOT_PRESSED.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveIconStateOpen() {
            this.iconElement().shouldHave(Condition.attribute("data-state", InputStateCalculator.ValidInputState.OPEN.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveIconStateClosed() {
            this.iconElement().shouldHave(Condition.attribute("data-state", InputStateCalculator.ValidInputState.CLOSED.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveIconStateNotPressed() {
            this.iconElement().shouldHave(Condition.attribute("data-state", InputStateCalculator.ValidInputState.NOT_PRESSED.toString()));
            return this.self();
        }

        public HaInputWebElementFunctions shouldHaveIconStateShortPress() {
            this.iconElement().shouldHave(Condition.attribute("data-state", InputStateCalculator.ValidInputState.SHORT_PRESS.toString()));
            return this.self();
        }
    }
}
