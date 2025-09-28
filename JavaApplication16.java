package javaapplication16;
import java.util.*;

public class JavaApplication16 {

    static class Thresholds { double min=25.0, target=40.0, max=80.0; }
    static class Tank { double min=95.0, max=115.0, level=110.0; }
    static class Pump { double headGain=20.0; }
    static class Junction { String name; double demandLps; Junction(String n,double d){ name=n; demandLps=d; } }

    static double hazenWilliamsHeadloss(double lengthKm, double diamMm, double flowLps, double C) {
        double L = lengthKm * 1000.0;
        double D = diamMm / 1000.0;
        double Q = Math.max(0.0, flowLps) / 1000.0;
        if (D <= 0.0 || Q <= 0.0) return 0.0;
        return 10.67 * L * Math.pow(Q, 1.852) / (Math.pow(C, 1.852) * Math.pow(D, 4.87));
    }

    public static void main(String[] args) {
        int hours = 24;
        String scenario = "base";
        int snapshotHour = 0;

        if (args.length >= 1) {
            for (int i=0;i<args.length;i++) {
                if ("--hours".equals(args[i]) && i+1<args.length) hours = Integer.parseInt(args[++i]);
                else if ("--scenario".equals(args[i]) && i+1<args.length) scenario = args[++i];
                else if ("--snapshot".equals(args[i]) && i+1<args.length) snapshotHour = Integer.parseInt(args[++i]);
            }
        } else {
            Scanner sc = new Scanner(System.in);
            System.out.print("Enter hours (default 24): ");
            String inH = sc.nextLine().trim();
            if (!inH.isEmpty()) { try { hours = Math.max(1, Integer.parseInt(inH)); } catch (Exception ignored) {} }

            System.out.print("Enter scenario [base|no_leaks|pump_outage|burst_j1|valve_j2|reservoir_low] (default base): ");
            String inS = sc.nextLine().trim();
            if (!inS.isEmpty()) scenario = inS;

            System.out.print("Enter snapshot hour to display (0.." + (hours-1) + ", default 0): ");
            String inSnap = sc.nextLine().trim();
            if (!inSnap.isEmpty()) { try { snapshotHour = Integer.parseInt(inSnap); } catch (Exception ignored) {} }
        }

        snapshotHour = Math.max(0, Math.min(hours-1, snapshotHour));

        Thresholds th = new Thresholds();
        Tank tank = new Tank();
        Pump pump = new Pump();
        List<Junction> junctions = Arrays.asList(
                new Junction("Junction_J1",70.0),
                new Junction("Junction_J2",40.0),
                new Junction("Junction_J3",30.0)
        );

        Map<String, Double> baseLeaks = new HashMap<>();
        baseLeaks.put("Junction_J2", 3.0);

        double[] baseCurve = new double[]{
                0.6,0.55,0.5,0.5,0.55,0.7,0.9,1.0,1.05,1.1,1.0,0.95,
                0.9,0.95,1.0,1.05,1.1,1.15,1.0,0.9,0.85,0.8,0.7,0.65
        };

        List<Map<String,Object>> hourRows = new ArrayList<>();

        for (int h=0; h<hours; h++) {
            double mult = baseCurve[h%24];

            double totalDemand = 0.0;
            for (Junction j: junctions) totalDemand += j.demandLps * mult;

            Map<String, Double> leaks = new HashMap<>(baseLeaks);
            if ("no_leaks".equals(scenario)) leaks.clear();
            if ("burst_j1".equals(scenario) && h>=15 && h<17)
                leaks.put("Junction_J1", leaks.getOrDefault("Junction_J1",0.0)+20.0);

            double leakTotal = leaks.values().stream().mapToDouble(Double::doubleValue).sum();

            double headGain = pump.headGain;
            if ("pump_outage".equals(scenario) && h>=7 && h<=10) headGain = 0.0;

            double headroom = Math.max(0.0, tank.max - tank.level + headGain/5.0);
            double supplyCap = 220.0;
            if ("reservoir_low".equals(scenario) && h>=0 && h<6) supplyCap = 120.0;
            double supply = Math.min(supplyCap, 50.0 + headroom*3.0);

            double area = 1000.0;
            double dlevel = (supply - (totalDemand + leakTotal)) * 3600.0 / 1000.0 / area;
            tank.level = Math.max(tank.min, Math.min(tank.max, tank.level + dlevel));

            Map<String, Double> pressures = new LinkedHashMap<>();
            for (Junction j: junctions) {
                double demand = j.demandLps * mult;
                double pathLenKm = j.name.contains("J1") ? 0.8 : (j.name.contains("J2") ? 1.1 : 1.4);
                double diamMm = j.name.contains("J2") ? 300.0 : 350.0;
                if ("valve_j2".equals(scenario) && j.name.contains("J2")) {
                    pathLenKm *= 1.8;
                    diamMm = Math.max(200.0, diamMm - 50.0);
                }
                double hf = hazenWilliamsHeadloss(pathLenKm, diamMm, Math.max(1.0, demand), 110.0);
                double p = Math.max(0.0, tank.level - hf);
                pressures.put(j.name, round2(p));
            }

            long belowMin = pressures.values().stream().filter(p->p < th.min).count();
            long within = pressures.values().stream().filter(p->p >= th.min && p <= th.target).count();
            long above = pressures.values().stream().filter(p->p > th.target).count();

            Map<String,Object> row = new LinkedHashMap<>();
            row.put("h", h);
            row.put("demand_Lps", round2(totalDemand));
            row.put("supply_Lps", round2(supply));
            row.put("leak_Lps", round2(leakTotal));
            row.put("tank_level_m", round2(tank.level));
            row.put("pressures_m", pressures);
            row.put("below_min_cnt", (int)belowMin);
            row.put("within_cnt", (int)within);
            row.put("above_target_cnt", (int)above);
            hourRows.add(row);
        }

        int pressureViolationHours = 0;
        double sumNRW = 0.0;
        double sumTank = 0.0;
        for (Map<String,Object> r: hourRows) {
            if (((int)r.get("below_min_cnt")) > 0) pressureViolationHours++;
            double leak = ((Number)r.get("leak_Lps")).doubleValue();
            double supply = ((Number)r.get("supply_Lps")).doubleValue();
            sumNRW += (leak / (supply + 1e-6)) * 100.0;
            sumTank += ((Number)r.get("tank_level_m")).doubleValue();
        }
        double avgNRW = round2(sumNRW / hourRows.size());
        double avgTank = round2(sumTank / hourRows.size());

        System.out.println("\n=== KPIs ===");
        System.out.println("scenario: " + scenario);
        System.out.println("hours_simulated: " + hours);
        System.out.println("pressure_violation_hours: " + pressureViolationHours);
        System.out.println("avg_non_revenue_water_pct: " + avgNRW);
        System.out.println("avg_tank_level_m: " + avgTank);

        Map<String,Object> snap = hourRows.get(snapshotHour);
        System.out.println("\nSnapshot hour " + snapshotHour + ": " + toJsonLike(snap));
        System.out.println("\nScenarios: base | no_leaks | pump_outage | burst_j1 | valve_j2 | reservoir_low");
    }

    static double round2(double v){ return Math.round(v*100.0)/100.0; }

    static String toJsonLike(Map<String,Object> m){
        StringBuilder sb=new StringBuilder("{");
        boolean first=true;
        for (Map.Entry<String,Object> e: m.entrySet()){
            if(!first) sb.append(", ");
            first=false;
            sb.append("\"").append(e.getKey()).append("\": ");
            Object val=e.getValue();
            if (val instanceof String) {
                sb.append("\"").append(val).append("\"");
            } else if (val instanceof Map){
                sb.append("{");
                boolean f2=true;
                Map<?,?> inner = (Map<?,?>) val;
                for (Object k2: inner.keySet()){
                    if(!f2) sb.append(", ");
                    f2=false;
                    Object v2 = inner.get(k2);
                    sb.append("\"").append(k2).append("\": ").append(v2 instanceof String ? "\"" + v2 + "\"" : v2);
                }
                sb.append("}");
            } else {
                sb.append(val);
            }
        }
        sb.append("}");
        return sb.toString();
    }
}
