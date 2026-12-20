# Clock parsha artwork

The event-free clock tile has an optional artwork region. The current Vayechi trial still expires at the end of the displayed Hebrew week. Events, the user's parsha visibility setting, space and contrast take precedence.

## Future AI integration

- `ClockTileBar` allocates the region, independent of the artwork source. `ParshaArtwork` accepts a Compose `Painter` and fits it without stretching or cropping. White tint uses its alpha as an ink mask.
- `ParshaArtworkSlot.request` is a state flow containing the actual measured display region (physical pixels, logical dp, density, aspect ratio, parsha and reading date). It becomes null when the artwork is hidden or leaves the composition. It is not based on screen resolution or hard-coded asset dimensions.
- `ParshaArtworkRequest.prompt()` includes the exact measured pixel dimensions and target aspect ratio, transparent background, monochrome ink constraints and the traditional Orthodox Jewish parsha illustration style. AI APIs may only support fixed image sizes: request the closest supported aspect ratio, compose for the target ratio, then fit the transparent artwork into the region.
- A future provider can observe the flow, debounce layout changes and cache artwork by parsha, reading date, dimensions and style. Keep existing art while a fitting replacement is prepared; validate that PNG artwork has transparent pixels and enforce a bounded decode size. On an event or empty request, cancel or defer new generation. Replace the painter with a cached bitmap without changing the clock layout.
- The trial does not contact any AI provider, add an image download or create a request scheduler. Future weeks and caching are separate work.
