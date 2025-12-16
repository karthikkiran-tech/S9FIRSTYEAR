import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

class BoothResult {
    String booth;
    String constituency;
    String party;
    int votes;
    int registered;

    BoothResult(String b, String c, String p, int v, int r) {
        booth = b;
        constituency = c;
        party = p;
        votes = v;
        registered = r;
    }
}

class ConstituencySummary {
    String constituency;
    Map<String, Integer> partyVotes;
    double turnout;
    String winner;
    int margin;

    private ConstituencySummary(Builder b) {
        constituency = b.constituency;
        partyVotes = b.partyVotes;
        turnout = b.turnout;
        winner = b.winner;
        margin = b.margin;
    }

    static class Builder {
        String constituency;
        Map<String, Integer> partyVotes = new HashMap<>();
        double turnout;
        String winner;
        int margin;

        Builder setConstituency(String c) { constituency = c; return this; }
        Builder setPartyVotes(Map<String,Integer> m) { partyVotes = m; return this; }
        Builder setTurnout(double t) { turnout = t; return this; }
        Builder setWinner(String w) { winner = w; return this; }
        Builder setMargin(int m) { margin = m; return this; }

        ConstituencySummary build() { return new ConstituencySummary(this); }
    }
}

class DuplicateBoothEntryException extends RuntimeException {
    DuplicateBoothEntryException(String msg) { super(msg); }
}

class MalformedVoteRowException extends RuntimeException {
    MalformedVoteRowException(String msg) { super(msg); }
}

interface Rule {
    void apply(List<BoothResult> rows);
}

class MalformedRowRule implements Rule {
    public void apply(List<BoothResult> rows) {
        for (BoothResult b : rows)
            if (b.votes < 0 || b.registered < 0)
                throw new MalformedVoteRowException("Negative values in booth: " + b.booth);
    }
}

class DuplicateCheckRule implements Rule {
    public void apply(List<BoothResult> rows) {
        Set<String> seen = new HashSet<>();
        for (BoothResult b : rows) {
            String key = b.booth + "-" + b.party;
            if (!seen.add(key))
                throw new DuplicateBoothEntryException("Duplicate booth-party: " + key);
        }
    }
}

interface TieBreakStrategy {
    String chooseWinner(List<Map.Entry<String,Integer>> sorted);
}

class SimpleTieBreak implements TieBreakStrategy {
    public String chooseWinner(List<Map.Entry<String,Integer>> sorted) {
        return sorted.get(0).getKey();
    }
}

abstract class AggregationJob {
    abstract List<ConstituencySummary> run(List<BoothResult> rows);
}

class ElectionAggregator extends AggregationJob {

    TieBreakStrategy tieBreak = new SimpleTieBreak();

    List<ConstituencySummary> run(List<BoothResult> rows) {

        Map<String, List<BoothResult>> grouped =
                rows.stream().collect(Collectors.groupingBy(b -> b.constituency));

        List<ConstituencySummary> output = new ArrayList<>();

        for (String c : grouped.keySet()) {

            List<BoothResult> list = grouped.get(c);

            Map<String, Integer> partyVotes =
                    list.stream().collect(Collectors.groupingBy(
                            b -> b.party,
                            Collectors.summingInt(b -> b.votes)
                    ));

            int totalVotes = list.stream().mapToInt(b -> b.votes).sum();
            int totalReg = list.stream().mapToInt(b -> b.registered).sum();
            double turnout = totalReg == 0 ? 0 : (double) totalVotes / totalReg * 100;

            List<Map.Entry<String,Integer>> sorted =
                    partyVotes.entrySet().stream()
                            .sorted((x,y) -> y.getValue() - x.getValue())
                            .toList();

            String winner = tieBreak.chooseWinner(sorted);
            int margin = sorted.size() > 1
                    ? sorted.get(0).getValue() - sorted.get(1).getValue()
                    : sorted.get(0).getValue();

            output.add(new ConstituencySummary.Builder()
                    .setConstituency(c)
                    .setPartyVotes(partyVotes)
                    .setTurnout(turnout)
                    .setWinner(winner)
                    .setMargin(margin)
                    .build());
        }
        return output;
    }
}

public class ElectionResultAggregator {

    static List<Rule> rules = List.of(
            new MalformedRowRule(),
            new DuplicateCheckRule()
    );

    public static void main(String[] args) {

        Scanner sc = new Scanner(System.in);
        List<BoothResult> rows;

        System.out.print("Enter CSV file name: ");
        String file = sc.nextLine();

        if (!Files.exists(Paths.get(file))) {
            System.out.println("File not found");
            return;
        }

        try {
            rows = loadCSV(file);
            applyRules(rows);
            System.out.println("File loaded successfully");
            System.out.println("Rows loaded: " + rows.size());
        } catch (Exception e) {
            System.out.println(e.getMessage());
            return;
        }

        while (true) {
            System.out.println("\n1.Aggregate  2.Winners  3.Export  4.Exit");
            System.out.print("Enter choice: ");
            int choice = sc.nextInt();

            try {
                switch (choice) {

                    case 1 -> {
                        ElectionAggregator ag = new ElectionAggregator();
                        writeSummary(ag.run(rows));
                        System.out.println("Aggregation completed");
                    }

                    case 2 -> {
                        printWinners(rows);
                        writeWinners(rows);
                        System.out.println("winners.txt generated");
                    }

                    case 3 -> {
                        writeAudit(rows);
                        System.out.println("audit.txt generated");
                    }

                    default -> {
                        System.out.println("Exit");
                        return;
                    }
                }
            } catch (Exception e) {
                System.out.println(e.getMessage());
            }
        }
    }

    static List<BoothResult> loadCSV(String file) throws Exception {
        List<BoothResult> list = new ArrayList<>();

        for (String s : Files.readAllLines(Paths.get(file))) {
            if (s.trim().isEmpty() || s.startsWith("booth")) continue;

            String[] a = s.split(",");
            if (a.length != 5)
                throw new MalformedVoteRowException("Bad row format");

            list.add(new BoothResult(
                    a[0].trim(),
                    a[1].trim(),
                    a[2].trim(),
                    Integer.parseInt(a[3].trim()),
                    Integer.parseInt(a[4].trim())
            ));
        }
        return list;
    }

    static void writeSummary(List<ConstituencySummary> list) throws Exception {
        PrintWriter pw = new PrintWriter("constituency_summary.csv");
        pw.println("constituency,winner,margin,turnout");
        for (ConstituencySummary c : list)
            pw.println(c.constituency + "," + c.winner + "," + c.margin + "," + c.turnout);
        pw.close();
    }

    static void writeWinners(List<BoothResult> rows) throws Exception {
        ElectionAggregator ag = new ElectionAggregator();
        PrintWriter pw = new PrintWriter("winners.txt");
        for (ConstituencySummary c : ag.run(rows))
            pw.println(c.constituency + "," + c.winner + "," + c.margin);
        pw.close();
    }

    static void writeAudit(List<BoothResult> rows) throws Exception {
        PrintWriter pw = new PrintWriter(new FileWriter("audit.txt", true));
        pw.println("Audit Session");
        for (BoothResult b : rows)
            pw.println(b.booth + "," + b.votes);
        pw.println("----");
        pw.close();
    }

    static void printWinners(List<BoothResult> rows) {
        ElectionAggregator ag = new ElectionAggregator();
        for (ConstituencySummary c : ag.run(rows))
            System.out.println(c.constituency + " → " + c.winner + " (+" + c.margin + ")");
    }

    static void applyRules(List<BoothResult> rows) {
        for (Rule r : rules) r.apply(rows);
    }
}
