# Northwoods ADV

A motorcycle riding game for Android (and Windows) about the rides the Northwoods ADV club takes
around New Hampshire. Every route is generated from a seed and a few sliders: highway, back roads,
gravel and rough Class VI roads through hills, villages, brooks and woods, followed on a handlebar
GPS. The focus is the riding: how a big adventure bike behaves on pavement, and on New
Hampshire's unmaintained Class VI roads.

## What's in this first version

**Routes** (`gen/`)
- **The Northwoods Sampler.** The ride that comes with the game: five miles of everything. It
  sets out on a highway through a village and over a river bridge, turns onto gravel, then into a
  rough Class VI road with hero sections and a ford, and comes back out over gravel and pavement.
- **Route generator.** Make your own from a seed and sliders, with a map of the route and its
  elevation profile as you go:
  - **Length:** 2 to 500 miles: a quick blast after work, or a week on the road. The slider
    goes up by ratios, so short rides still get most of its travel.
  - **One-way or loop:** a loop comes back round to where it set out, arriving along the road it
    left on. No two loops are the same shape: lumpy, stretched, dented, and now and then crossing
    themselves, like real rides.
  - **Pavement** and **Class VI:** the share of each, with gravel making up the rest.
  - **Hills:** from flat to steep, both the road grades and the hills around them.
  - **Twists:** from straight to tight.
  - **Water:** brooks, fords, ponds, and a river under a bridge.
  - **Heroes:** how many hero sections the Class VI roads get.
  - **Villages:** side roads with houses and farms, churches, stores and historical markers.
    Long rides also pass through a bigger town every 40 to 60 km.
- **Seeds.** The same seed and sliders always make the same route, so a friend can ride yours:
  read them the seed and settings. *Random* rolls a new one; < and > step through them. Your last
  few routes stay on the main menu.
- **How a route is laid out.** A string of named roads: out along pavement, onto gravel, into
  the Class VI and back out, in the shares the sliders ask for (longer routes go round more than
  once, meeting a highway every 60 km or so). A road that won't fit is taken back up and laid
  another way, backing up a road or two if it has to. A loop rides out by way of a handful of
  waypoints scattered unevenly round the start (near and far, often stretched one way, sometimes
  doubling back across the middle), adds a detour if there's ride to spare, and heads for home
  once what's left is about what it takes to get back (judged by how winding its roads have been
  so far), coming in from behind the start along a smooth curve. Where the route turns onto the
  next road, the road it leaves carries on past the junction. Rougher roads bend tighter and more
  often, highways sweep, and the route never runs alongside itself. It may cross itself, though,
  at a crossroads: well across (50 degrees or more), away from other junctions, with both roads
  graded to meet level and flat there (no bank), and no hero section or fallen tree on it. The land is shaped around it: roads climb at grades their kind can
  manage (highways about 6%, Class VI up to 17% and more in a hero section), with hills and
  ridges rising away from them, channels where brooks run, the land falling away below
  overlooks, and level beds under ponds. The land is made a kilometre square at a time as the
  ride needs it (and the same every time), so a 500-mile route loads in seconds.
- **Earthworks.** Where a road runs across a hillside it is cut into it: a steep bank of bare
  soil on the uphill side (blasted rock cuts in places on maintained roads) and a built-up fill
  slope on the downhill side. Bridges span between their ends; brooks are piped under
  maintained roads and forded on Class VI.
- **Banked corners.** Paved and gravel roads are banked through their bends, more on the faster
  roads.
- **Woods.** In stretches of back road and Class VI the canopy closes overhead: roadside trees
  lean out over the road and the light under them is dappled shade.

**Along the road** (`world/SceneryBuilder.kt`, drawn by `render/SceneryMesh.kt`)
- **Intersections.** Where roads meet, the junction looks like one.
  - Lesser roads get a stop sign and a painted stop line, and the lines on the road break where
    another road comes in.
  - Green street-name blades show both road names ("BEAR NOTCH RD").
  - The GPS names the road you turn onto ("Left onto Bear Notch Road"). Where the route changes
    road at a junction without much of a bend, the GPS tells you too ("Continue onto ...").
- **Buildings.** Houses and farms where the side roads say people live, each with a lawn
  cleared from the woods and a driveway and mailbox: houses in New England colours, red barns
  (some with gambrel roofs), silos, sheds, and a white steepled church in each village. Farms
  come with a farmhouse, barn, silo, hay bales, a board or rail fence along the road, and a stone
  wall at the back of the field.
- **Roadside.**
  - Guard rails on high fills and over water, and railings on bridges.
  - Stone walls and fences where fields meet the road, and old stone walls running through the
    woods along back roads.
  - Speed limit signs, curve warnings before tight bends, and "Brake for Moose" signs on the
    main roads.
  - All of this stays off Class VI roads and trails.
- **Places worth knowing.** Only towns, villages and the notable sights get a marker on the GPS
  and a card as you ride by, and they're kept at least a mile apart:
  - Towns and villages, with a green town-line sign on the way in and out, and a centre of their
    own: a main street of shops and civic buildings (general store, diner, hardware, bank, town
    hall, post office, library and so on) shoulder to shoulder behind a sidewalk, with awnings
    and street lamps; and, more often than not, a green with a white church facing
    it and a bandstand, a war memorial or both, a flagpole and benches. Which shops, which side
    of the road, whether there's a green and what's on it all come from the route's seed, so a
    route's towns are always the same and no two are quite alike.
  - Summits (with a fire tower), named with their height, and with a view.
  - Waterfalls in sight of the road: a brook pouring 10 to 25 m over a rock ledge into a pool,
    white water streaking down and spray rising, the trees cleared between it and the road.
  - Overlooks with a "Scenic view" sign, a bench and a pair of coin binoculars at a low wall.
    Each one is placed where the country lies open for miles: the land drops away below the wall
    into a valley with a hamlet down in it (a church spire, houses, a farm), and mountains stand
    beyond, the highest with bare rocky tops. Away from the route the country rises into ranges
    like that everywhere. Near an overlook or a summit the air clears and you see further.
  - Now and then a big named boulder.
  The rest (churches, general stores, historical markers, covered bridges, the other erratics in
  the woods) are still there to see, just not announced. On the GPS, towns are named zoomed
  further out than the sights, and a name that would overlap another is left off.
- **Covered bridges,** housed in barn-red walls and a roof you ride through.
- **Solid.** Buildings, silos, towers and big boulders stop the bike, just as trees do.
- **Ride setup.** Choosing a route (the Sampler, one from the generator, or one of your recent
  routes) leads to the ride setup: the riding assists (difficulty, steering, ABS, traction and wheelie
  control, gears, walking pace) on one tab and the conditions (season, start time, time speed)
  on another, and the group ride on a third, then *Confirm and start*. The choices are
  remembered for the next ride.
- **Group rides.** Ride with up to four computer riders from the club, on the other club
  bikes in a mix of paints (each in their own colour of helmet), and choose your place in the line: leading, in the middle, or the
  sweep at the back. Each rider keeps a gap that suits the speed and the going: about two
  seconds on tarmac (staggered left and right at speed), more on gravel, more again on Class VI,
  and hero sections one at a time, waiting at the bottom until the rider ahead is through.
  Riders in front ease off, then pull up and wait for anyone who drops back; anyone close
  behind makes the leaders press on a little; riders behind close up when the gap opens. Nobody
  stops in the middle of a rock garden if they can help it, and at the end of the route they
  pull up in a line. Pass someone (say they've gone down) and you take their place in the line;
  *Place* in the pause menu moves you to another spot and the group re-forms around you. The
  others show as orange dots on the GPS. Choose *their pace*: **Leisurely** (at the speed limits,
  easy in the corners, picking their way through the Class VI), **Spirited** (quicker on the
  straights and long sweepers, a good clip on Class VI) or **Quick** (well over the limits, and
  the Class VI as fast as it goes with a fall now and then). Everyone reads the ground ahead and
  slows for sharp ledges and water bars. At night their headlights light the road, and you hear
  each bike's own engine, louder as they come close. Bikes that touch push each other aside at
  walking pace; closing at more than about 7 mph puts both riders down.
  When one of the club leads, they pull over at the sights and places along the way: off to the
  side of the road, the rest of the group stopping in line behind. Once everyone is in, the stop
  lasts a while (the HUD counts it down) and then the leader sets off again. Leisurely stops at
  most things worth a look (views, summits, waterfalls, towns and villages), every few miles;
  Spirited only at the best views, a dozen or more miles apart; Quick only at a scenic view, and
  only after 35 miles or more. When you lead, stopping is up to you. Ride on past and the stop's
  over.
- **Enjoy the view.** Stop near a sight or a place (a view, summit, waterfall, town, village and
  so on: group ride or not) and an "Enjoy the view" button comes up (V on a keyboard). Everyone
  pulls in and parks in a line on the shoulder on the sight's side of the road, in their order in
  the group, bikes angled in on their side stands; then they get off and stand by their bikes
  looking at it (anyone a way off rolls in from down the road). The camera leaves the bike and
  turns slowly round from the best spot to take it in; tap the screen to swap to a wide shot from
  up behind the bikes looking past them at the sight (from a spot clear of trees, or up over the
  treetops in thick woods), and tap again to go back. **Group photo** (just *Photo* riding alone)
  fades to the group lined up for a picture: bikes side by side with the sight behind them, each
  rider standing in front of their own bike, waving or giving a thumbs-up, and the photographer
  placed so no lamp post, sign or tree is in the way; the flash goes off. *Back to the view*
  returns. A small Exit sits in the corner and fades after a few seconds with the other buttons; a
  tap brings them back (Esc also leaves). On leaving, everyone's back on their bikes on the road,
  in their places. Riders behind you who are left far behind (a fall, say) are put back in their
  place while out of sight.
- **Saved progress.** Close the game (or go back to the menu) part way along a route and the
  next time you open that route you pick up where you left off: the main menu shows where
  you'll continue. *Back to start of route* in the pause menu starts it over, and finishing the
  route clears it.
- **Day and night.** The sun follows its real path over northern New Hampshire for the season,
  through golden hour and dusk to a starry night under a full moon. Pick the start time
  (morning, afternoon, golden hour, night, dawn, or the real clock) and how fast time passes (real
  time up to 120x) in the ride setup. The time of day shows above the dashboard and is saved with your
  ride.
- **Headlights.** Each bike throws its own beam (the GS with its auxiliary lights is the
  brighter). Toggle them with the Lights button or L.
- **Offline.** Nothing is downloaded: every route is made on the device.

**GPS**
- **Collapsible.** Hide the map to a one-line next-turn strip with the Hide button.
- **GPS display.** A track-up moving map with your route in magenta, roads styled by type (Class
  VI dashed brown), and your breadcrumb trail.
- **Directions and data.** Next turn and its distance (with the name of the road you turn
  onto), an off-route warning, distance remaining, elevation, heading and odometer.
  Landmarks show on the map.

**Physics** (`core/src/main/kotlin/.../physics`)
- **Tyres.** A combined-slip model with a friction circle, so braking or wheelspin eats cornering
  grip. Each surface has its own grip, peak slip and slide behaviour: pavement lets go suddenly,
  while gravel and sand keep pushing, so you can steer a slide with the throttle.
- **Leaning.** Lean comes from the real moment balance about the contact patches, so turning
  requires countersteering. In the default *lean assist* mode a virtual rider does the
  countersteering for the lean you ask for; *countersteer* mode gives you the bars directly.
  Below 5 mph the bike stays upright and the bars steer directly. Above that, lean fades in by
  10 mph and then grows with speed.
- **Chassis.** Unsprung wheels on tyre springs, plus digressive fork and shock damping. Wheels
  envelope rocks and ledges rather than passing through them, and the contact normal pushes back
  on square edges. That is also why ruts grab the front wheel, off-camber corners push you
  downhill, and climbs cost power.
- **Drivetrain and aids.** Engine torque curve, 6-speed gearbox and auto-clutch. ABS (with
  rear-lift mitigation), traction control and wheelie control all run on the same physics and can
  each be switched off; ABS can be set to front only for off-road riding.
- **Class VI roads** get procedural ruts with a grass crown, embedded rocks, wet and dry ledge,
  water bars, washouts on steep pitches, mud holes in low spots, and fords where they cross
  streams. Fallen trees and large rocks lie across Class VI roads (and only those), at fixed
  spots so you can learn the line. Paved back roads get frost heaves and potholes; gravel roads get washboard and loose
  edges.
- **Hero sections.** Some stretches of Class VI road get properly hard, a few hundred metres at
  a time, marked by an orange "HERO SECTION" board at each end and drawn in orange on the GPS:
  - The trail drops steeply into a hollow over rock steps and climbs out the other side (up to
    about 30%).
  - Often there's a long ford along the bottom, up to about 40 cm deep.
  - Oversized boulders crowd alternate sides of the trail, so you pick a line between them.
  - The rock is wet and slick, and the mud is deeper.

  Ride in at either end and a banner tracks your progress. Come out of the far end without going
  down, and without leaving the trail for more than a moment, and it counts. Each section counts
  once per ride. The total is kept, with milestones at 1, 5, 10, 25, 50 and 100 sections cleared
  (*Into the Rough* through *Northwoods Immortal*). See them under **Achievements** on the main
  menu, with each bike's paint achievements (still secret until earned). Auto-ride doesn't
  count.
- **Rider technique.**
  - Stand on the pegs for better absorption on rough ground.
  - Shift your weight forward or back.
  - In the air, throttle and rear brake pitch the bike, just as they do on a real bike.
  - Hold the rear brake at a standstill with no throttle to paddle backwards with your feet.
- **Water crossings** have a water surface with moving ripples. Riding through throws a wake of
  rings off both wheels and spray off the front.
- **Sound.** The engine, wind and tyres are synthesised from the physics. The tyres sound
  different on each surface (gravel crunch, rock knocks, mud, splashing water) without harsh
  static.
- **Crashes.** Lowsides, tip-overs, looping a wheelie, going over the bars, trees, buildings and boulders, casing a
  landing, and drowning the bike in deep water. After a crash, or any time from the pause
  menu with **Reset position**, you're put back on the route a few metres behind.

## Adventure mode

Choose the play mode on the **Mode** tab of the ride setup: **Free ride** (just ride), or
**Adventure mode**, which turns on features that make a long route a real trip. Adventure mode
is being built one feature at a time; so far it has:

- **Fuel.** Each bike has its real tank (Himalayan 15 L / 4.0 gal with 3 L reserve, GS 20 L /
  5.3 gal with 4 L reserve) and burns fuel like the real one. Consumption comes from the
  engine itself: the power it makes plus what it loses to its own friction and pumping, which
  grows with its size and revs, at an efficiency set so that a steady cruise in top gear uses the
  bike's real figure (Himalayan 3.4 L/100 km, about 69 mpg, at 50 mph; GS 4.75 L/100 km, about
  50 mpg, at 56 mph). So it's thirstier revved hard, flat out (the mixture runs rich wide open)
  and at high speed, nearly nothing on a closed throttle (fuel cut on the overrun), and a big
  engine burns more idling. Near empty the engine coughs, then dies; the bike rolls to a stop.
- **Fuel gauge** above the dash: E to F, amber on reserve and flashing red nearly dry, with
  what's in the tank, the range at your recent consumption and how far to the next gas station
  on the route.
- **Gas stations** on paved roads near towns: every town on a paved road has one, some villages
  do, and a long ride never goes more than about 75 miles without one where there's a paved road
  to put it on (never on gravel or Class VI). Each is a canopy over a pump island, a store with
  its name and a tall sign with the price of regular; names are invented ("Birchwell Gas &
  Grocery", "Granite State Fuel"). They're on the GPS as orange squares.
- **Filling up.** Stop at the pumps and press **Fill up** (it shows the price a gallon, or a
  litre in metric); a notice then says how much went in and what it cost.
- **Running dry.** Out of fuel (or on reserve, from the pause menu), **Call a clubmate for
  fuel**: they bring a gallon in a can, and 40 minutes go by on the clock.
- What's in the tank is saved with your place on the route.

## Bikes

Pick a bike in the **Garage** (main menu, *Bike*). Each one has its own physics, engine sound
and 3D model, and the garage shows it on a turntable you can spin with a drag. Bikes carry their
owner's name; the garage model is finely detailed (cables, bolts, chain links, gauge needles),
while a lighter version of the same model is used on the road. Club members'
bikes are added one at a time in `core/src/main/kotlin/.../bikes/Bikes.kt`.

- **Donovan's Royal Enfield Himalayan 411**, modelled on the real bike as Donovan has it set up:
  - Rock Red, with a tall screen, phone mount, Tusk handguards, crash bars, tank guards, skid
    plate, pannier frames and rear rack.
  - Three more factory paint schemes to earn: Lake Blue (blue over white), White Flame from the
    Scram 411 (white and red), and Pine Green (camouflage on the tank, side panels and fenders).
    Each is unlocked by an achievement on the road; what it takes stays a secret until you've
    done it, when a notice tells you. Pick unlocked paints in the garage (tap the paint over
    the bike to open the list); the choice is
    remembered for each bike. Only riding the Himalayan itself counts (not auto-ride). Each
    bike's paints are earned only on that bike; see them all under **Achievements**.
  - 411 cc air/oil-cooled single (24 hp at 6,500 rpm, 32 N m at 4,000-4,500), 5-speed.
  - 207 kg with the accessories; 15 L tank (3 L reserve), about 3.4 L/100 km (69 mpg) at
    50 mph.
  - 21"/17" spoked wheels on knobbies, 200/180 mm travel, 26.5 deg rake.
  - The engine sound is the real bike: Donovan recorded it holding idle, 1,900, 2,850, 4,000
    and 4,800 rpm. The game plays one recorded firing cycle per firing, blended between the two
    recordings nearest the current rpm, with the single's natural cycle-to-cycle lope.
  - Ridden with a 90 kg rider, it does 0-100 km/h in about 15 s and tops out near 125 km/h.
- **Franco's BMW R 1250 GS** in Style Rallye, modelled from Franco's photos:
  - Blue tank over black shrouds with the red and white flash, the boxer's cylinders out behind
    silver upper and lower crash bars.
  - Franco's lights: yellow square pods beside the beak (they glow), round seven-LED driving
    lights and small fogs below, the LED headlight behind a mesh guard.
  - A 360 camera on a tall pole at the front, a tall stickered screen, a portrait Garmin on the
    left of the bars (the helmet view's map shows on it) and a CarPlay screen over the TFT.
  - Silver pannier frames with dry bags on the rack and the aluminium tool box in the left
    frame, black side covers filling out the space under the seat, Telelever front, single-sided Paralever
    with the shaft on the left, cross-spoked 19"/17" wheels on knobbies.
  - 1,254 cc ShiftCam boxer (136 hp, 143 N m), 6-speed, about 265 kg as set up, 20 L tank
    (4 L reserve), about 4.75 L/100 km (50 mpg) at 56 mph; 0-100 km/h in
    about 4.5 s with a 90 kg rider. A synthesised boxer note until Franco records the real one.
  - Three more paint schemes to earn on the GS, kept secret until earned like the Himalayan's:
    Triple Black, Adventure Racing Red and the 40 Years GS Edition (Austin yellow and black).
- **Mid-weight ADV twin**: the original generic 100 hp stand-in.

### Recording a bike's engine

Record the bike in neutral holding steady revs (idle, then roughly 2k, 3k, 4k and 5k) for about
20 s each, phone close to the exhaust. Then build a grain bank:

```
cd tools/engine-samples
python3 make_grains.py ../../assets/sounds/<bike>.grains <bike>/idle.mp3 <bike>/2k.mp3 ...
```

The tool measures each take's real rpm from its firing rate, so the labels don't need to be
exact. Point the bike's `EngineSound` at the new asset (`grainAsset`).

### Navigation screen

In the helmet view the moving map is shown on the bike's own phone or GPS rather than the HUD
(the speed and rpm move to the top right). Each bike's look declares where its screen is with a
`NavScreen`: centre, lit-area width and height in metres, tilt toward the rider, and whether it
sits on the bars (and steers) or on the frame. The map is rendered to a texture of that shape,
and the helmet camera tilts down as far as needed to keep the screen in frame, seated or standing,
so a new bike only needs its device's position and size. A bike without a `NavScreen` keeps the
map on the HUD.

## Difficulty

The **Difficulty** setting (ride setup, *Riding assists*) defaults to *Easy*:

- **Easy** adds a stabiliser that holds the lean you ask for and shrugs off knocks from rocks and
  ruts, keeps the bike tracking where it's pointed over bumps, keeps the chassis level over
  obstacles, gives 40% more tyre grip (80% more sideways) and a riding buddy who pushes you out
  when you're stuck.
- **Normal** gives a lighter stabiliser and 20-35% more grip, and still has the buddy push.
- **Realistic** is pure physics.

The suspension is set up plush for trail riding: 270/260 mm of travel (rally-style), about 35%
sag, soft high-speed damping that soaks up sharp hits, a progressive bottoming cushion, and
aired-down tyres.

## Controls

| | Phone | Keyboard |
|---|---|---|
| Lean / steer | Joystick (left thumb, appears where you touch) | A / D or arrows |
| Weight fore / aft | Joystick up / down | R / V |
| Throttle | GAS slider (right edge) | W / Up (Shift = gentle) |
| Front brake | FRONT BRAKE slider | S / Down |
| Rear brake (hold at a stop to reverse) | REAR button | Space |
| Stand on pegs | Stand button | F |
| Hide / show GPS map | Hide / Map button | |
| Gears (manual mode) | Gear buttons | Q / E |
| Camera | Camera button | C |
| Map zoom | + / - | M |
| Auto-ride demo | Auto button | P |
| Headlights | Lights button | L |

## Playing on Windows

1. On GitHub open *Actions*, pick the latest successful *Build* run, and download the
   **nwadv-windows** artifact at the bottom of the page (you must be signed in).
2. Unzip it (GitHub wraps it in a zip; inside is `NorthwoodsADV-windows.zip`, unzip that too).
3. Open the `NorthwoodsADV` folder and run `NorthwoodsADV.exe`. Java comes with it; nothing to
   install. Windows SmartScreen may say "Windows protected your PC" because the app isn't signed:
   click *More info*, then *Run anyway*.

Ride with the keyboard (see Controls). Your settings, routes and progress are kept in
`%USERPROFILE%\.prefs`.

## Building

The Android APK is built by GitHub Actions on every push (*Actions → Build → artifacts →
nwadv-android*). To build locally you need JDK 17+ and the Android SDK:

    ./gradlew :core:test                 # physics and data tests
    ./gradlew :android:assembleDebug     # APK in android/build/outputs/apk/debug
    ./gradlew :desktop:run                             # desktop version for development
    ./gradlew :desktop:run --args="--seed 48213 --miles 12"   # straight into a generated route

Desktop development flags include `--sampler` (ride the Northwoods Sampler), `--seed <n>` with
`--miles`, `--pavement`, `--classvi`, `--hills`, `--twists`, `--water`, `--heroes` and
`--villages` (0 to 1) and `--loop`, `--generator` (open the route generator, on those settings
if given), `--setup` (open the ride setup for the route), `--adventure` (Adventure mode),
`--fuel <litres>` (start with that much in the tank), `--start-at fuel:<n>[:<metres back>]` (at,
or short of, the route's nth gas station) and `--dump-scenery` (print what was placed along the
route).

The Android module is only included when an Android SDK is found, so the game code can still be
built and tested without one.

### Layout

- `core/`: all game code (Kotlin, libGDX): route generator (`gen/`), world, terrain, physics,
  rendering, HUD
- `android/`: Android launcher (vibration)
- `desktop/`: desktop launcher (also packaged for Windows)
