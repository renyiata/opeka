package app.opeka.mobile.data

/** An invented plan, as the server writes it. */
object TestPlans {
    const val RIDE = """{"schema":1,"id":"row-1","version":1,"name":"Tempo","sport":"bike","steps":[
        {"type":"ramp","role":"warmup","seconds":600,"from_pct":50.0,"to_pct":70.0},
        {"type":"repeat","count":2,"steps":[{"type":"steady","role":"work","seconds":600,"pct":80.0},{"type":"steady","role":"recover","seconds":300,"pct":55}]}]}"""
    private const val BRICK = """{"id":"brick","name":"Brick, easy run","purpose":"Invented purpose.","how":"Invented how.","minutes":100}"""

    fun workout(id: String, day: String, sport: String, more: String) =
        """{"id":"$id","local_date":"$day","week":1,"part":"morning","sport":"$sport",$more}"""

    fun run(id: String, day: String) = workout(
        id, day, "run",
        """"name":"Easy run with drills","purpose":"Run tall.","how":"Slowly.","minutes":27,"rpe":2.5,"easy_pace":true,"drills":["march"],
        "lines":["22 min easy at RPE 3.","5 min of drills: March."],"blocks":[[1320,3.0],[300,3.0]]""",
    )

    fun ride(id: String, day: String) = workout(id, day, "indoor_bike", """"name":"Tempo","minutes":40,"rpe":4.5,"ride":$RIDE""")

    fun swim(id: String, day: String) =
        workout(id, day, "swim", """"name":"Open-water practice","minutes":40,"rpe":3.0,"place":"open_water","lines":["40 min at RPE 3."],"blocks":[[2400,3.0]]""")

    fun lift(id: String, day: String) = workout(id, day, "strength", """"name":"Lower body","minutes":30,"strength":["lower"],"half_sets":true""")

    /** Two parts with the IDs "bike" and "run". */
    fun brick(day: String, sport: String) = listOf(
        workout("bike", day, sport, """"name":"Brick ride","minutes":80,"rpe":3.5,"lines":["1 hr, 20 min at RPE 3-4."],"ride":$RIDE,"brick":$BRICK"""),
        workout("run", day, "run", """"name":"Brick run","minutes":20,"rpe":3.5,"lines":["20 min easy at RPE 3."],"blocks":[[1200,3.0]],"brick":$BRICK"""),
    )

    fun json(vararg workouts: String) =
        """{"workouts":[${workouts.joinToString()}],"new":1,"drill_rules":{"run":["Skip them when anything hurts."]},"drills":{"march":{"name":"March",
        "amount":"2 x 20 m","why":"It teaches you to stand tall.","how":["Walk tall"],"feel":["Tall"],"mistakes":[{"wrong":"You lean back","fix":"Lift it less"}]}}}"""

    val INJURY_RULES = SeasonPlan.InjuryRules(4, listOf("foot", "knee", "hip"), 2, 7, 14)

    /** With what the cards about injuries need. */
    fun season(vararg workouts: String) = of(*workouts).copy(
        started = "2026-12-07",
        injury = INJURY_RULES,
        templates = of(
            workout("bike-endurance", "", "indoor_bike", """"name":"Endurance","minutes":60,"rpe":3.0,"ride":{"schema":1,"id":"b","version":1,
                "name":"Endurance","sport":"bike","steps":[{"type":"ramp","role":"warmup","seconds":600,"from_pct":45,"to_pct":60},
                {"type":"steady","role":"work","seconds":3000,"pct":62.0}]}"""),
            workout("swim-technique", "", "swim", """"name":"Technique","minutes":40,"rpe":3.0,"place":"pool""""),
        ).workouts,
    )

    /** As the server sends them: with the ID of the library, and without a day. */
    fun withTemplates(vararg templates: String) = of().copy(templates = of(*templates).workouts)

    fun of(vararg workouts: String) = checkNotNull(SeasonPlan.read(json(*workouts)))
}
