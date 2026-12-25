package chnu.edu.portfolio.domain;

import java.util.List;

public final class RiskQuestionnaire {

    public static final int VERSION = 1;
    public static final int MIN_VALUE = 1;
    public static final int MAX_VALUE = 3;

    public record Option(int value, String text) {
    }

    public record Question(String id, String text, List<Option> options) {
    }

    public record Result(RiskProfileType profile, int score) {
    }

    public static final List<Question> QUESTIONS = List.of(
            new Question("horizon", "На який строк ви готові вкласти кошти?", List.of(
                    new Option(1, "До 1 року"), new Option(2, "Від 1 до 3 років"), new Option(3, "Понад 3 роки"))),
            new Question("loss-tolerance", "Яке тимчасове зменшення вкладення ви готові прийняти?", List.of(
                    new Option(1, "Не більше 5 %"), new Option(2, "До 20 %"), new Option(3, "Понад 20 %"))),
            new Question("experience", "Який у вас досвід інвестування?", List.of(
                    new Option(1, "Лише депозити"), new Option(2, "Облігації або фонди"),
                    new Option(3, "Акції, частки бізнесу, деривативи"))),
            new Question("share-of-savings", "Яку частку заощаджень ви плануєте інвестувати?", List.of(
                    new Option(1, "Понад 50 %"), new Option(2, "Від 20 до 50 %"), new Option(3, "Менше 20 %"))),
            new Question("reaction", "Що ви зробите, якщо вартість вкладення знизиться на 15 %?", List.of(
                    new Option(1, "Продам, щоб обмежити втрати"), new Option(2, "Чекатиму відновлення"),
                    new Option(3, "Докуплю за нижчою ціною"))));

    private RiskQuestionnaire() {
    }

    public static Result evaluate(List<Integer> answers) {
        if (answers == null || answers.size() != QUESTIONS.size()) {
            throw new IllegalArgumentException("Expected " + QUESTIONS.size() + " answers");
        }
        int score = 0;
        for (Integer answer : answers) {
            if (answer == null || answer < MIN_VALUE || answer > MAX_VALUE) {
                throw new IllegalArgumentException("Answer values must be between 1 and 3");
            }
            score += answer;
        }
        RiskProfileType profile = score <= 8 ? RiskProfileType.CONSERVATIVE
                : score <= 11 ? RiskProfileType.MODERATE : RiskProfileType.AGGRESSIVE;
        return new Result(profile, score);
    }
}
