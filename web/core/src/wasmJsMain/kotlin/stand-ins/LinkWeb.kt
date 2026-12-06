// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.core.protocol.link

/** Wi-Fi (TCP) radios need a raw socket, which browsers don't allow. Only here so shared code can ask "is this TCP?". */
abstract class TcpStreamLink private constructor() : StreamLink
