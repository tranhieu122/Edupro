export async function readAssistantResponse(response) {
    const contentType = response.headers.get('Content-Type') || '';
    if (!contentType.toLowerCase().includes('json')) {
        if (!response.ok) {
            const error = new Error('Máy chủ phản hồi không hợp lệ (' + response.status + ').');
            error.status = response.status;
            throw error;
        }
        return null;
    }

    let result = null;
    try {
        result = await response.json();
    } catch {
        if (!response.ok) {
            const error = new Error('Máy chủ phản hồi JSON không hợp lệ (' + response.status + ').');
            error.status = response.status;
            throw error;
        }
        return null;
    }
    if (!response.ok) {
        const error = new Error((result && (result.detail || result.message)) || 'Không thể xử lý yêu cầu.');
        error.code = result?.code;
        error.status = response.status;
        throw error;
    }
    return result;
}

export async function requestWithFreshSession(send, sessionId, clearSession) {
    try {
        return await send(sessionId);
    } catch (error) {
        if (!sessionId || error.status !== 404 || error.code !== 'NOT_AVAILABLE') throw error;
        clearSession();
        return send(null);
    }
}
