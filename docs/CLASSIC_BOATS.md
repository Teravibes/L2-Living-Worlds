# Classic P110 boats and static objects

Classic players near a dock were disconnected when a boat broadcast its state, and when anyone boarded.
Boats are now visible and rideable. Deploy GameServer.jar only; no data, config or client change.

## Server packets (converted)

The Classic 2.5 bodies equal the native bodies; only the opcode differs. The native body is copied under the Classic opcode.

| Native packet | Classic opcode |
| --- | --- |
| VehicleInfo | 0x60 |
| VehicleDeparture | 0x6C |
| VehicleStarted | 0xC0 |
| GetOnVehicle | 0x6E |
| GetOffVehicle | 0x6F |
| MoveToLocationInVehicle | 0x7E |
| StopMoveInVehicle | 0x7F |
| ServerObjectInfo | 0x92 (Fairy Tree quest monsters, run-speed-0 NPCs) |

## Client requests (mapped to the native handlers)

RequestGetOnVehicle 0x53, RequestGetOffVehicle 0x54, RequestMoveToLocationInVehicle 0x75, CannotMoveAnymoreInVehicle 0x76.
Layouts equal the native requests; a body of any other length is rejected like the other P110 requests. The native
boarding, range and movement checks are unchanged.

Position checks on a boat: Classic keeps sending ValidatePosition (0x59) with the boat id; the native handler already
ignores it while the player is in a vehicle. Nothing else is needed.

## Already correct

UserInfo and CharInfo already carry the boat id and, for CharInfo, the in-boat position, exactly like the Classic 2.5 writers.

## Not sent

ValidateLocationInVehicle and VehicleCheckLocation are never sent by the server, so they have no codec.

## Needs a live Classic check

Walk onto a docked boat, ride a full trip, get off, and watch another Classic and an Interlude client doing the same.
Stand near a Fairy Tree quest monster (27185-27188).
