# The simulated networks

`NetworkTest.kt` (phone) and `NetworkTests.cs` (Windows) play ten minutes of sound without a clock.

* **Good:** every frame arrives 3 to 12 ms after it was sent.
* **Search:** eight pauses of 61 to 106 ms, 0.4 s apart. Measured on 1 January 2027 on the owner's
  laptop, as the round trip to the router. The same pattern appeared each time Windows was told to
  search for other networks, and by itself twice in seven minutes. The tests repeat it every 60 and 120 s,
  which is more often than measured.
* **Weak:** a pause every 3 to 15 s, made up. Up to 220 ms on the phone, up to 190 ms on Windows.

TCP keeps the order, so nothing is lost: what waited during a pause arrives all at once.
